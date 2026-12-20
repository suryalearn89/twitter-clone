package twitter;

import static twitter.App.*;
import static twitter.Store.*;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.datastax.oss.driver.api.core.cql.Row;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
class Tweets {
    final Store db;
    final Auth auth;
    final Media media;
    Tweets(Store db,Auth auth,Media media){
        this.media=media;
        this.auth=auth;
        this.db=db;
        db.query("CREATE TABLE IF NOT EXISTS current_app.posts(id timeuuid PRIMARY KEY, author uuid, body text, kind text, parent timeuuid, version bigint, deleted boolean)");
        db.query("CREATE TABLE IF NOT EXISTS current_app.requests(actor uuid, request uuid, id timeuuid, digest text, PRIMARY KEY((actor,request)))");
        db.query("CREATE TABLE IF NOT EXISTS current_app.days(owner uuid, feed text, bucket date, PRIMARY KEY((owner,feed),bucket)) WITH CLUSTERING ORDER BY (bucket DESC)");
        db.query("CREATE TABLE IF NOT EXISTS current_app.feed_entries(owner uuid, feed text, bucket date, id timeuuid, PRIMARY KEY((owner,feed,bucket),id)) WITH CLUSTERING ORDER BY (id DESC)");
    }
    record Draft(String body,String kind,UUID parentId,List<String> mediaIds){}
    record Change(String body){}
    record Post(UUID id,UUID authorId,String body,String kind,UUID parentId,Instant createdAt,long version,List<String> mediaIds){}
    static Instant time(UUID id){return Instant.ofEpochMilli(Uuids.unixTimestamp(id));}
    static void validate(Draft d){
        valid(d.body(),1,280);
        if(d.mediaIds()!=null&&d.mediaIds().size()>1)throw error(400,"One attachment per post");
        if(d.kind()==null||!Set.of("post","quote","reply").contains(d.kind())||d.kind().equals("post")!=(d.parentId()==null))throw error(400,"Invalid parent");
    }
    Post visible(UUID id){
        Post first=null;
        while(id!=null){
            if(id.version()!=1)return null;
            Row row=db.query("SELECT * FROM current_app.posts WHERE id=?",id).one();
            if(row==null||row.getBoolean("deleted"))return null;
            if("repost".equals(row.getString("kind"))){
                var state=Engagement.read(db,row.getUuid("parent"),row.getUuid("author"),"repost");
                if(!state.active()||!id.equals(state.activity()))return null;
            }
            if(first!=null&&first.kind().equals("repost")&&first.parentId().equals(id))
                first=new Post(first.id(),first.authorId(),row.getString("body"),first.kind(),id,first.createdAt(),first.version(),media.ids(id));
            if(first==null)first=new Post(id,row.getUuid("author"),row.getString("body"),row.getString("kind"),row.getUuid("parent"),time(id),row.getLong("version"),media.ids(id));
            id=row.getUuid("parent");
        }
        return first;
    }
    @GetMapping("/tweets/{id}")
    Post get(@PathVariable("id") UUID id){
        var post=visible(id);
        if(post==null)throw error(404,"Unavailable");
        return post;
    }
    void index(UUID owner,String feed,UUID id){
        var bucket=time(id).atZone(ZoneOffset.UTC).toLocalDate();
        db.query("INSERT INTO current_app.days(owner,feed,bucket) VALUES(?,?,?)",owner,feed,bucket);
        db.query("INSERT INTO current_app.feed_entries(owner,feed,bucket,id) VALUES(?,?,?,?)",owner,feed,bucket,id);
    }
    @PostMapping("/tweets")
    @ResponseStatus(HttpStatus.CREATED)
    Post create(@RequestAttribute("viewer") UUID actor,@RequestHeader("Idempotency-Key") UUID key,@RequestBody Draft draft){
        validate(draft);
        if(draft.parentId()!=null)get(draft.parentId());
        var id=Uuids.timeBased();
        var digest=sign(actor.toString(),draft.kind()+"/"+draft.parentId()+"/"+draft.mediaIds()+"/"+draft.body()).split("[.]");
        String fingerprint=digest[digest.length-1];
        var claim=db.query("INSERT INTO current_app.requests(actor,request,id,digest) VALUES(?,?,?,?) IF NOT EXISTS",actor,key,id,fingerprint);
        if(!claim.wasApplied()){
            var row=db.query("SELECT * FROM current_app.requests WHERE actor=? AND request=?",actor,key).one();
            if(!fingerprint.equals(row.getString("digest")))throw error(409,"Key reused");
            id=row.getUuid("id");
        }
        media.attach(draft.mediaIds(),actor,id);
        index(actor,"author",id);
        if(draft.parentId()!=null)index(draft.parentId(),"original",id);
        db.query("INSERT INTO current_app.posts(id,author,body,kind,parent,version,deleted) VALUES(?,?,?,?,?,1,false) IF NOT EXISTS",
            id,actor,draft.body(),draft.kind(),draft.parentId());
        return get(id);
    }
    Post owned(UUID actor,UUID id){
        var p=get(id);
        if(p.kind().equals("repost"))throw error(400,"Undo the repost instead");
        if(!actor.equals(p.authorId()))throw error(403,"Owner required");
        return p;
    }
    @PatchMapping("/tweets/{id}")
    Post edit(@PathVariable("id") UUID id,@RequestAttribute("viewer") UUID actor,@RequestHeader("If-Match") long version,@RequestBody Change change){
        var p=owned(actor,id);
        if(p.version()!=version||!db.query("UPDATE current_app.posts SET body=?,version=? WHERE id=? IF version=? AND deleted=false",
            valid(change.body(),1,280),version+1,id,version).wasApplied())throw error(412,"Version changed");
        return get(id);
    }
    @DeleteMapping("/tweets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable("id") UUID id,@RequestAttribute("viewer") UUID actor){
        var p=owned(actor,id);
        if(!db.query("UPDATE current_app.posts SET deleted=true,body='',version=? WHERE id=? IF version=?",p.version()+1,id,p.version()).wasApplied())throw error(409,"Concurrent change");
    }
    @GetMapping({"/users/{id}/tweets","/tweets/{id}/replies"})
    Page list(@PathVariable("id") UUID id,@RequestAttribute("viewer") UUID actor,@RequestParam(name="limit",defaultValue="20") int limit,
              @RequestParam(name="cursor",required=false) String cursor,jakarta.servlet.http.HttpServletRequest request){
        checkLimit(limit);
        boolean replies=request.getRequestURI().endsWith("/replies");
        if(replies)get(id); else auth.placement(id.toString());
        String feed=replies?"original":"author",scope=actor+"/"+feed+"/"+id;
        String value=decode(scope,cursor);
        UUID last=value==null?null:UUID.fromString(value);
        LocalDate start=last==null?LocalDate.MAX.withYear(9999):time(last).atZone(ZoneOffset.UTC).toLocalDate();
        List<Post> items=new ArrayList<>();
        int scanned=0;
        for(var day:db.query("SELECT bucket FROM current_app.days WHERE owner=? AND feed=? AND bucket<=?",id,feed,start)){
            var bucket=day.getLocalDate("bucket");
            UUID bound=last!=null&&bucket.equals(start)?last:Uuids.endOf(bucket.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()-1);
            for(var row:db.query("SELECT id FROM current_app.feed_entries WHERE owner=? AND feed=? AND bucket=? AND id<? LIMIT 200",id,feed,bucket,bound)){
                var next=row.getUuid("id");
                var post=visible(next);
                if(post!=null&&(!replies||post.kind().equals("reply")))items.add(post);
                if(++scanned==200||items.size()==limit)return new Page(items,sign(scope,next.toString()));
            }
        }
        return new Page(items,null);
    }
}
