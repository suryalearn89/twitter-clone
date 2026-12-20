package twitter;

import static twitter.App.*;
import static twitter.Store.*;
import com.fasterxml.jackson.databind.*;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/search")
class Search {
    volatile String active;
    static String indexName(int generation){return "/current-search-v"+generation;}
    final String endpoint="http://"+host("search")+":9200";
    final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    final ObjectMapper json;
    final Auth auth;
    final Tweets tweets;
    final JdbcTemplate sql;
    boolean initialized;
    long retryAt;
    Search(Events events,Tweets tweets){
        this.auth=events.auth;this.tweets=tweets;sql=events.sql;json=events.json;
        sql.execute("CREATE TABLE IF NOT EXISTS search_state(id INT PRIMARY KEY,generation INT NOT NULL,rebuild BOOLEAN DEFAULT FALSE)");
        sql.update("INSERT IGNORE INTO search_state(id,generation) VALUES(1,1)");
        active=indexName(sql.queryForObject("SELECT generation FROM search_state WHERE id=1",Integer.class));
        sql.execute("CREATE TABLE IF NOT EXISTS search_queue(eid CHAR(36) PRIMARY KEY,pending BOOLEAN DEFAULT TRUE,INDEX(pending))");
    }
    @KafkaListener(topics={"users.v1","tweets.v1"},groupId="current.search.v1")
    void receive(String text,Acknowledgment ack)throws Exception{
        var id=json.readTree(text).path("eventId").asText();
        sql.update("INSERT IGNORE INTO search_queue(eid) SELECT eid FROM change_log WHERE eid=? AND topic IN ('users.v1','tweets.v1')",id);
        ack.acknowledge();
    }
    HttpResponse<String> send(String method,String path,String body)throws Exception{
        var req=HttpRequest.newBuilder(URI.create(endpoint+path)).timeout(Duration.ofSeconds(4))
            .header("Content-Type",path.endsWith("_bulk")?"application/x-ndjson":"application/json")
            .method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body)).build();
        return http.send(req,HttpResponse.BodyHandlers.ofString());
    }
    static final String MAPPING="""
        {"settings":{"number_of_shards":1,"number_of_replicas":0},
        "mappings":{"dynamic":"strict","properties":{
        "category":{"type":"keyword"},"id":{"type":"keyword"},"revision":{"type":"long"},
        "deleted":{"type":"boolean"},"username":{"type":"keyword"},"displayName":{"type":"text"},
        "body":{"type":"text"},"hashtags":{"type":"keyword"},"authorId":{"type":"keyword"},
        "createdAt":{"type":"date"}}}}
        """;
    static Map<String,Object> document(Events.Event e,boolean person){
        var p=e.payload();
        boolean hidden=e.eventType().equals("Deleted")||"repost".equals(p.get("kind"));
        var doc=new HashMap<String,Object>();
        doc.put("category",person?"users":"tweets");doc.put("id",e.entityId());
        doc.put("revision",e.entityVersion());doc.put("deleted",hidden);
        if(!hidden){
            if(person){
                doc.put("username",p.get("username"));doc.put("displayName",p.get("displayName"));
            }else{
                doc.put("authorId",p.get("authorId"));doc.put("createdAt",p.get("createdAt"));
                doc.put("body",p.get("body"));doc.put("hashtags",Trends.extract((String)p.get("body")));
            }
        }
        return doc;
    }
    @Scheduled(fixedDelay=1200)
    void index(){
        if(System.currentTimeMillis()<retryAt)return;
        try{
            if(sql.queryForObject("SELECT rebuild FROM search_state WHERE id=1",Boolean.class))rebuild();
            int status=send("HEAD",active,null).statusCode();
            if(status==404){
                initialized=false;
                if(send("PUT",active,MAPPING).statusCode()!=200)throw new IllegalStateException();
            }else if(status!=200)throw new IllegalStateException();
            if(!initialized){
                sql.update("""
                    INSERT INTO search_queue(eid) SELECT eid FROM change_log
                    WHERE published IS NOT NULL AND topic IN ('users.v1','tweets.v1')
                    ON DUPLICATE KEY UPDATE pending=true
                    """);
                initialized=true;
            }
            var rows=sql.queryForList("""
                SELECT q.eid,c.topic,c.envelope FROM search_queue q JOIN change_log c ON c.eid=q.eid
                WHERE q.pending=true ORDER BY c.seq DESC LIMIT 150
                """);
            if(rows.isEmpty())return;
            var completed=write(active,rows);
            sql.batchUpdate("UPDATE search_queue SET pending=false WHERE eid=?",completed);
            if(completed.size()!=rows.size())throw new IllegalStateException();
        }catch(Exception e){
            retryAt=System.currentTimeMillis()+5000;
            System.err.println("Search indexing deferred: "+e.getClass().getSimpleName());
        }
    }
    List<Object[]> write(String destination,List<Map<String,Object>> rows)throws Exception{
            var bulk=new StringBuilder();
            for(var row:rows){
                var event=json.readValue((String)row.get("envelope"),Events.Event.class);
                var doc=document(event,"users.v1".equals(row.get("topic")));
                bulk.append(json.writeValueAsString(Map.of("index",Map.of("_id",doc.get("category")+"-"+event.entityId(),
                    "version",event.entityVersion(),"version_type","external")))).append('\n');
                bulk.append(json.writeValueAsString(doc)).append('\n');
            }
            var response=send("POST",destination+"/_bulk",bulk.toString());
            if(response.statusCode()!=200)throw new IllegalStateException();
            var items=json.readTree(response.body()).path("items");
            var completed=new ArrayList<Object[]>();
            for(int i=0;i<rows.size();i++){
                int code=items.path(i).path("index").path("status").asInt();
                if(code==409||code/100==2)completed.add(new Object[]{rows.get(i).get("eid")});
            }
            return completed;
    }
    // The single indexing worker serializes publication with rebuild. Kafka
    // can keep enqueuing new writes while the old index continues serving.
    void rebuild()throws Exception{
        int generation=sql.queryForObject("SELECT generation FROM search_state WHERE id=1",Integer.class)+1;
        String next=indexName(generation);
        if(send("HEAD",next,null).statusCode()==404&&send("PUT",next,MAPPING).statusCode()!=200)
            throw new IllegalStateException();
        long end=sql.queryForObject("SELECT COALESCE(MAX(seq),0) FROM change_log",Long.class);
        long cursor=0;
        while(cursor<end){
            var rows=sql.queryForList("""
                SELECT seq,eid,topic,envelope FROM change_log WHERE seq>? AND seq<=?
                AND published IS NOT NULL AND topic IN ('users.v1','tweets.v1') ORDER BY seq LIMIT 150
                """,cursor,end);
            if(rows.isEmpty())break;
            if(write(next,rows).size()!=rows.size())throw new IllegalStateException();
            cursor=(long)rows.getLast().get("seq");
        }
        if(send("POST",next+"/_refresh",null).statusCode()!=200)throw new IllegalStateException();
        sql.update("UPDATE search_state SET generation=?,rebuild=false WHERE id=1",generation);
        active=next;
        initialized=false;
    }
    static String tag(String input){
        var value=java.text.Normalizer.normalize(valid(input,1,120),java.text.Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        if(!value.startsWith("#"))value="#"+value;
        if(!Trends.HASHTAG.matcher(value).matches())throw error(400,"Enter one hashtag");
        return value;
    }
    static Object clause(boolean people,String query,String hashtag){
        if(hashtag!=null){
            if(people||query!=null)throw error(400,"Choose one search mode");
            return Map.of("term",Map.of("hashtags",tag(hashtag)));
        }
        String q=valid(query,1,120);
        if(!people)return Map.of("match",Map.of("body",Map.of("query",q,"operator","and")));
        String name=valid(q.replaceFirst("^@",""),1,120).toLowerCase(Locale.ROOT);
        return Map.of("bool",Map.of("should",List.of(Map.of("prefix",Map.of("username",name)),
            Map.of("match_bool_prefix",Map.of("displayName",Map.of("query",name,"operator","and")))),"minimum_should_match",1));
    }
    @GetMapping("/{category:users|tweets}")
    Page search(@RequestAttribute("viewer") String viewer,@PathVariable("category") String category,
        @RequestParam(name="q",required=false) String query,@RequestParam(name="hashtag",required=false) String hashtag,
        @RequestParam(name="limit",defaultValue="20") int limit,@RequestParam(name="cursor",required=false) String cursor){
        checkLimit(limit);
        boolean people=category.equals("users");
        var match=clause(people,query,hashtag);
        String scope=viewer+"/"+category+"/"+(hashtag==null?"q="+query:"tag="+hashtag);
        String after=decode(scope,cursor);
        var request=new HashMap<String,Object>();
        request.put("size",limit+1);
        request.put("sort",List.of(Map.of(people?"username":"createdAt",people?"asc":"desc"),Map.of("id","asc")));
        request.put("query",Map.of("bool",Map.of("filter",List.of(Map.of("term",Map.of("category",category)),
            Map.of("term",Map.of("deleted",false)),match))));
        try{
            if(after!=null)request.put("search_after",json.readTree(Base64.getUrlDecoder().decode(after)));
            var response=send("POST",active+"/_search",json.writeValueAsString(request));
            if(response.statusCode()!=200)throw new IllegalStateException();
            var result=json.readTree(response.body());
            if(result.path("timed_out").asBoolean()||result.path("_shards").path("failed").asInt()>0)throw new IllegalStateException();
            var hits=result.path("hits").path("hits");
            List<Object> items=new ArrayList<>();
            for(int i=0;i<Math.min(limit,hits.size());i++){
                var doc=hits.get(i).path("_source");
                var id=doc.path("id").asText();
                long version=doc.path("revision").asLong();
                if(people){
                    var user=auth.users.read(auth.placement(id),id);
                    if(user.version()==version)items.add(user);
                }else{
                    var post=tweets.visible(UUID.fromString(id));
                    if(post!=null&&post.version()==version)items.add(post);
                }
            }
            return new Page(items,hits.size()>limit?sign(scope,Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.writeValueAsBytes(hits.get(limit-1).path("sort")))):null);
        }catch(Exception e){throw error(503,"Search temporarily unavailable. Try again shortly.");}
    }
}
