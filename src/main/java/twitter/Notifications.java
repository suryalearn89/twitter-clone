package twitter;

import static twitter.App.*;
import static twitter.Store.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/v1/notifications")
class Notifications {
    final JdbcTemplate sql;
    final Tweets tweets;
    record Notice(long id,String type,String actorId,String targetId,boolean read){}
    record Connection(String viewer,String sid,long last){}
    final Map<SseEmitter,Connection> listeners=new ConcurrentHashMap<>();
    Notifications(Auth auth,Tweets tweets){
        sql=auth.db;this.tweets=tweets;
        sql.execute("""
          CREATE TABLE IF NOT EXISTS inbox(
          seq BIGINT AUTO_INCREMENT PRIMARY KEY,event_id CHAR(36) UNIQUE,recipient CHAR(36),
          actor CHAR(36),kind VARCHAR(32),target CHAR(36),seen BOOLEAN DEFAULT FALSE,
          INDEX(recipient,seq),INDEX(recipient,seen))
          """);
    }
    void project(Events.Event e){
        String actor,recipient,target,kind;
        var p=e.payload();
        switch(e.eventType()){
            case "Followed" -> {
                actor=p.get("viewer").toString();recipient=p.get("author").toString();target=actor;kind="follow";
            }
            case "Liked","Reposted" -> {
                actor=p.get("actor").toString();target=p.get("tweet").toString();
                var post=tweets.visible(UUID.fromString(target));
                if(post==null)return;
                recipient=post.authorId().toString();kind=e.eventType().equals("Liked")?"like":"repost";
            }
            case "Created","Updated" -> {
                if(!"reply".equals(p.get("kind")))return;
                actor=p.get("authorId").toString();target=e.entityId();kind="reply";
                var parent=tweets.visible(UUID.fromString(p.get("parentId").toString()));
                if(parent==null||tweets.visible(UUID.fromString(target))==null)return;
                recipient=parent.authorId().toString();
            }
            default -> {return;}
        }
        if(actor.equals(recipient))return;
        String unique=kind.equals("reply")?target:e.eventId().toString();
        sql.update("INSERT IGNORE INTO inbox(event_id,recipient,actor,kind,target) VALUES(?,?,?,?,?)",unique,recipient,actor,kind,target);
    }
    List<Notice> fetch(String viewer,long bound,int limit,boolean newer){
        String suffix=newer?"seq>? ORDER BY seq":"seq<? ORDER BY seq DESC";
        return sql.query("SELECT * FROM inbox WHERE recipient=? AND "+suffix+" LIMIT ?",
            (r,i)->new Notice(r.getLong("seq"),r.getString("kind"),r.getString("actor"),r.getString("target"),r.getBoolean("seen")),viewer,bound,limit);
    }
    record Inbox(List<Notice> items,long unreadCount,String nextCursor){}
    @GetMapping
    Inbox list(@RequestAttribute("viewer") String viewer,@RequestParam(name="limit",defaultValue="20") int limit,
               @RequestParam(name="cursor",required=false) String cursor){
        checkLimit(limit);
        String scope="inbox/"+viewer;
        String position=decode(scope,cursor);
        var items=fetch(viewer,position==null?Long.MAX_VALUE:Long.parseLong(position),limit,false);
        return new Inbox(items,sql.queryForObject("SELECT COUNT(*) FROM inbox WHERE recipient=? AND seen=false",Long.class,viewer),
            items.size()==limit?sign(scope,""+items.getLast().id):null);
    }
    @PutMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@RequestAttribute("viewer") String viewer,@PathVariable("id") long id){
        if(sql.update("UPDATE inbox SET seen=true WHERE recipient=? AND seq=?",viewer,id)==0)throw error(404,"Missing notification");
    }
    @GetMapping(value="/stream",produces="text/event-stream")
    SseEmitter stream(@RequestAttribute("viewer") String viewer,@RequestAttribute("sid") String sid,
                      @RequestHeader(name="Last-Event-ID",required=false) Long last,
                      @RequestParam(name="after",defaultValue="0") long after){
        var emitter=new SseEmitter(120000L);
        listeners.put(emitter,new Connection(viewer,sid,last==null?after:last));
        emitter.onCompletion(()->listeners.remove(emitter));
        emitter.onTimeout(()->listeners.remove(emitter));
        emitter.onError(e->listeners.remove(emitter));
        return emitter;
    }
    @Scheduled(fixedDelay=1200)
    void push(){
        listeners.forEach((emitter,c)->{
            try{
                if(sql.queryForObject("SELECT COUNT(*) FROM sessions WHERE sid=? AND revoked=false AND expires>UNIX_TIMESTAMP()",Integer.class,c.sid)==0){
                    listeners.remove(emitter);emitter.complete();return;
                }
                var notices=fetch(c.viewer,c.last,50,true);
                for(var n:notices)emitter.send(SseEmitter.event().id(""+n.id).data(n));
                if(notices.isEmpty())emitter.send(SseEmitter.event().comment("keepalive"));
                else listeners.replace(emitter,c,new Connection(c.viewer,c.sid,notices.getLast().id));
            }catch(Exception ex){listeners.remove(emitter);emitter.complete();}
        });
    }
}
