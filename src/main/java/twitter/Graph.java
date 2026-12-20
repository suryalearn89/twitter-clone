package twitter;

import static twitter.App.*;
import static twitter.Store.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
class Graph {
    final Store db;
    final Auth auth;
    Graph(Store store,Auth auth){
        this.auth=auth;
        db=store;
        db.query("CREATE TABLE IF NOT EXISTS current_app.following(viewer uuid,stripe int,author uuid,active boolean,generation bigint,changed timestamp,PRIMARY KEY((viewer,stripe),author))");
        db.query("CREATE TABLE IF NOT EXISTS current_app.followers(author uuid,stripe int,viewer uuid,PRIMARY KEY((author,stripe),viewer))");
    }
    static int stripe(UUID id){return Math.floorMod(id.hashCode(),16);}
    boolean active(UUID viewer,UUID author){
        var row=db.query("SELECT active FROM current_app.following WHERE viewer=? AND stripe=? AND author=?",viewer,stripe(author),author).one();
        return row!=null&&row.getBoolean("active");
    }
    @GetMapping("/me/following/{id}")
    Map<String,Boolean> state(@RequestAttribute("viewer") UUID viewer,@PathVariable("id") UUID id){
        auth.placement(id.toString());
        return Map.of("following",active(viewer,id));
    }
    @RequestMapping(value="/me/following/{id}",method={RequestMethod.PUT,RequestMethod.DELETE})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(@RequestAttribute("viewer") UUID viewer,@PathVariable("id") UUID id,jakarta.servlet.http.HttpServletRequest req){
        auth.placement(id.toString());
        if(viewer.equals(id))throw error(400,"Cannot follow yourself");
        boolean follow=req.getMethod().equals("PUT");
        if(follow)db.query("INSERT INTO current_app.followers(author,stripe,viewer) VALUES(?,?,?)",id,stripe(viewer),viewer);
        for(int attempt=0;attempt<8;attempt++){
            var row=db.query("SELECT active,generation FROM current_app.following WHERE viewer=? AND stripe=? AND author=?",viewer,stripe(id),id).one();
            if(row==null){
                if(!follow||db.query("INSERT INTO current_app.following(viewer,stripe,author,active,generation,changed) VALUES(?,?,?,true,1,toTimestamp(now())) IF NOT EXISTS",viewer,stripe(id),id).wasApplied())return;
            }else{
                long generation=row.getLong("generation");
                if(row.getBoolean("active")==follow||db.query("UPDATE current_app.following SET active=?, generation=?,changed=toTimestamp(now()) WHERE viewer=? AND stripe=? AND author=? IF generation=?",
                    follow,generation+1,viewer,stripe(id),id,generation).wasApplied())return;
            }
        }
        throw error(409,"Concurrent follow change");
    }
    @GetMapping({"/users/{id}/followers","/users/{id}/following"})
    Page list(@PathVariable("id") UUID id,@RequestAttribute("viewer") UUID actor,@RequestParam(name="limit",defaultValue="20") int limit,
              @RequestParam(name="cursor",required=false) String cursor,jakarta.servlet.http.HttpServletRequest req){
        checkLimit(limit);
        auth.placement(id.toString());
        String scope=actor+req.getRequestURI();
        boolean reverse=scope.endsWith("followers");
        String value=decode(scope,cursor);
        int start=value==null?0:Integer.parseInt(value.split(":")[0]);
        List<ProfileData> items=new ArrayList<>();
        int scanned=0;
        for(int i=start;i<16;i++){
            String column=reverse?"viewer":"author";
            String sql=reverse?"SELECT viewer FROM current_app.followers WHERE author=? AND stripe=?":"SELECT author,active FROM current_app.following WHERE viewer=? AND stripe=?";
            var rows=value!=null&&i==start?db.query(sql+" AND "+column+">? LIMIT 200",id,i,UUID.fromString(value.split(":")[1])):db.query(sql+" LIMIT 200",id,i);
            for(var row:rows){
                var candidate=row.getUuid(column);
                if(reverse?active(candidate,id):row.getBoolean("active"))items.add(auth.get(candidate.toString(),actor.toString()));
                if(++scanned==200||items.size()==limit)return new Page(items,sign(scope,i+":"+candidate));
            }
        }
        return new Page(items,null);
    }
}
