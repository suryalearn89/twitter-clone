package twitter;

import static twitter.App.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.Lazy;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/v1/media")
class Media {
    final JdbcTemplate sql;
    final org.springframework.beans.factory.ObjectProvider<Tweets> tweets;
    final ObjectsApi storage=new ObjectsApi.Stratus();
    final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    Media(Auth auth,org.springframework.beans.factory.ObjectProvider<Tweets> tweets){
        this.tweets=tweets;
        sql=auth.db;
        sql.execute("""
          CREATE TABLE IF NOT EXISTS uploads(id CHAR(36) PRIMARY KEY,owner CHAR(36),mime VARCHAR(30),bytes BIGINT,
          status VARCHAR(16),post_id CHAR(36),created DATETIME DEFAULT CURRENT_TIMESTAMP,
          attempts INT DEFAULT 0, INDEX(post_id),INDEX(status,created))
          """);
        if(sql.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='uploads' AND column_name='provider'",Integer.class)==0)
            sql.execute("ALTER TABLE uploads ADD COLUMN provider VARCHAR(12) NOT NULL DEFAULT 'local'");
        if(sql.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='uploads' AND column_name='layout_version'",Integer.class)==0)
            sql.execute("ALTER TABLE uploads ADD COLUMN layout_version INT NOT NULL DEFAULT 1");
    }
    record Keys(UUID owner, UUID id, int version) {
        static Keys persisted(Map<String,Object> row){
            return new Keys(UUID.fromString((String)row.get("owner")),UUID.fromString((String)row.get("id")),
                ((Number)row.get("layout_version")).intValue());
        }
        private String key(String kind){
            return switch(version){
                case 1 -> kind+"/"+id;
                case 2 -> "users/"+owner+"/"+kind+"/"+id;
                default -> throw new IllegalStateException("Unknown media key layout");
            };
        }
        String staging(){return key("staging");}
        String ready(){return key("ready");}
        String thumbnail(){return key("thumb");}
    }
    record Request(String mime,long size){}
    static void validate(Request r){
        if(r.mime==null||!Set.of("image/jpeg","image/png","video/mp4").contains(r.mime))throw error(400,"Choose PNG, JPEG or MP4");
        if(r.size<1||r.size>(r.mime.startsWith("image")?8:32)*1024*1024L)throw error(413,"Invalid file size");
    }
    String url(ObjectsApi storage,String key,String method){
        try{return storage.grant(key,method,true);}catch(Exception ex){
            System.err.println("Object signing unavailable "+ex.getClass().getSimpleName());
            throw error(503,"Object storage unavailable");
        }
    }
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Map<String,Object> request(@RequestAttribute("viewer") String viewer,@RequestBody Request r){
        validate(r);
        var id=UUID.randomUUID().toString();
        var keys=new Keys(UUID.fromString(viewer),UUID.fromString(id),2);
        String grant=url(storage,keys.staging(),"PUT");
        sql.update("INSERT INTO uploads(id,owner,mime,bytes,status,provider,layout_version) VALUES(?,?,?,?,'pending','stratus',?)",id,viewer,r.mime,r.size,keys.version());
        return Map.of("id",id,"uploadUrl",grant,"headers",Map.of("Content-Type",r.mime),"expiresAt",Instant.now().plusSeconds(300));
    }
    @PostMapping("/{id}/complete")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void complete(@PathVariable("id") UUID id,@RequestAttribute("viewer") String viewer){
        if(sql.update("UPDATE uploads SET status='processing' WHERE provider='stratus' AND id=? AND owner=? AND status='pending' AND created>NOW()-INTERVAL 10 MINUTE",id.toString(),viewer)==0)
            throw error(409,"Upload unavailable");
    }
    @GetMapping("/{id}")
    Map<String,Object> inspect(@PathVariable("id") UUID id,@RequestAttribute("viewer") String viewer){
        var rows=sql.queryForList("SELECT * FROM uploads WHERE provider='stratus' AND id=?",id.toString());
        if(rows.isEmpty())throw error(404,"Missing attachment");
        var r=rows.getFirst();
        if(!viewer.equals(r.get("owner"))&&(r.get("post_id")==null||tweets.getObject().visible(UUID.fromString((String)r.get("post_id")))==null))
            throw error(404,"Missing attachment");
        var result=new HashMap<String,Object>();
        result.put("status",r.get("status"));result.put("mime",r.get("mime"));
        if("ready".equals(r.get("status"))){
            var keys=Keys.persisted(r);
            result.put("readUrl",url(storage,keys.ready(),"GET"));
            result.put("thumbnailUrl",url(storage,keys.thumbnail(),"GET"));
        }
        return result;
    }
    void attach(List<String> ids,UUID owner,UUID post){
        if(ids==null||ids.isEmpty())return;
        if(ids.size()!=1)throw error(400,"One attachment per post");
        String id=uuid(ids.getFirst());
        if(sql.update("UPDATE uploads SET post_id=? WHERE provider='stratus' AND id=? AND owner=? AND status='ready' AND (post_id IS NULL OR post_id=?)",
            post.toString(),id,owner.toString(),post.toString())!=1)throw error(403,"Attachment unavailable");
    }
    List<String> ids(UUID post){
        return sql.queryForList("SELECT id FROM uploads WHERE provider='stratus' AND post_id=? AND status='ready'",String.class,post.toString());
    }
    static boolean signature(byte[] b,String mime){
        if(b.length<12)return false;
        return switch(mime){
            case "image/jpeg" -> (b[0]&255)==255&&(b[1]&255)==216&&(b[2]&255)==255;
            case "image/png" -> java.util.HexFormat.of().formatHex(b,0,8).equals("89504e470d0a1a0a");
            case "video/mp4" -> new String(b,4,4,java.nio.charset.StandardCharsets.US_ASCII).equals("ftyp");
            default -> false;
        };
    }
    void put(ObjectsApi storage,String key,Path path,String mime)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(storage.grant(key,"PUT",false))).timeout(Duration.ofSeconds(40))
            .header("Content-Type",mime).PUT(HttpRequest.BodyPublishers.ofFile(path)).build();
        if(client.send(request,HttpResponse.BodyHandlers.discarding()).statusCode()/100!=2)throw new IOException();
    }
    static void transcode(Path input,Path output,boolean video,int width)throws Exception{
        var args=new ArrayList<>(List.of("ffmpeg","-nostdin","-loglevel","error","-protocol_whitelist","file",
            "-max_alloc","67108864","-threads","1","-i",input.toString(),"-map_metadata","-1","-vf","scale='min("+width+",iw)':-2",
            "-threads","1"));
        if(video)args.addAll(List.of("-t","60","-c:v","libx264","-pix_fmt","yuv420p","-preset","veryfast","-c:a","aac","-movflags","+faststart"));
        else args.addAll(List.of("-frames:v","1","-q:v","3"));
        args.add(output.toString());
        Process process=new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if(!process.waitFor(75,TimeUnit.SECONDS)){process.destroyForcibly();throw new IllegalArgumentException();}
        if(process.exitValue()!=0||Files.size(output)==0)throw new IllegalArgumentException();
    }
    void process(ObjectsApi storage,Keys keys,String mime,long expected)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(storage.grant(keys.staging(),"GET",false))).timeout(Duration.ofSeconds(30)).build();
        var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
        var dir=Files.createTempDirectory("attachment-");
        boolean video=mime.startsWith("video");
        Path input=dir.resolve("source"),output=dir.resolve(video?"out.mp4":"out.jpg"),thumb=dir.resolve("preview.jpg");
        try{
            try(var body=response.body()){
                if(response.statusCode()!=200)throw new IOException();
                var bytes=body.readNBytes((int)expected+1);
                if(bytes.length!=expected||!signature(bytes,mime))throw new IllegalArgumentException();
                Files.write(input,bytes);
            }
            transcode(input,output,video,1280);
            transcode(output,thumb,false,320);
            put(storage,keys.thumbnail(),thumb,"image/jpeg");
            put(storage,keys.ready(),output,video?"video/mp4":"image/jpeg");
        }finally{
            for(var path:List.of(input,output,thumb,dir))Files.deleteIfExists(path);
        }
    }
    @Scheduled(fixedDelay=1200)
    void worker(){
        for(var row:sql.queryForList("SELECT * FROM uploads WHERE provider='stratus' AND status='processing' ORDER BY created LIMIT 2")){
            String id=(String)row.get("id");
            String status="ready";
            var keys=Keys.persisted(row);
            try{process(storage,keys,(String)row.get("mime"),(long)row.get("bytes"));}
            catch(IllegalArgumentException bad){status="rejected";}
            catch(Exception failure){
                System.err.println("Media worker "+failure.getClass().getSimpleName());
                status=(int)row.get("attempts")<3?"processing":"failed";
            }
            sql.update("UPDATE uploads SET status=?,attempts=attempts+1 WHERE id=?",status,id);
            if(!status.equals("processing"))try{storage.discard(keys.staging());}catch(Exception ignored){}
        }
    }
}
