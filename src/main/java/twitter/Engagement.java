package twitter;

import static twitter.App.*;
import com.datastax.oss.driver.api.core.cql.Row;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/v1/tweets/{id}")
class Engagement {
    static final int STRIPES=16;
    final Tweets tweets;
    final Events events;
    final Store db;
    final JedisPooled redis;
    final Map<UUID,Totals> aggregate=new ConcurrentHashMap<>();
    record Totals(long likes,long reposts,long expires){}
    record Summary(boolean liked,boolean reposted,long likes,long reposts){}
    record Reaction(UUID post,UUID actor,String kind,long revision,boolean active,UUID activity){
        static Reaction from(Row r){
            return new Reaction(r.getUuid("post_id"),r.getUuid("actor"),r.getString("kind"),
                r.getLong("revision"),r.getBoolean("active"),r.getUuid("activity"));
        }
        String entity(){return post+"/"+actor+"/"+kind;}
        String eventType(){return kind.equals("like")?(active?"Liked":"Unliked"):(active?"Reposted":"Unreposted");}
        String key(){return stripeKey(post,kind,Graph.stripe(actor));}
    }
    static String stripeKey(UUID post,String kind,int stripe){
        return "current:counts:{"+post+":"+kind+":"+stripe+"}";
    }
    Engagement(Tweets tweets,Users users,Events events){
        this.tweets=tweets;
        this.events=events;
        this.redis=users.cache;
        db=tweets.db;
        db.query("""
            CREATE TABLE IF NOT EXISTS current_app.reactions(
                post_id timeuuid,kind text,stripe int,actor uuid,revision bigint,
                active boolean,activity timeuuid,PRIMARY KEY((post_id,kind,stripe),actor))
            """);
    }
    static Reaction read(Store db,UUID post,UUID actor,String kind){
        var row=db.query("SELECT * FROM current_app.reactions WHERE post_id=? AND kind=? AND stripe=? AND actor=?",
            post,kind,Graph.stripe(actor),actor).one();
        return row==null?new Reaction(post,actor,kind,0,false,null):Reaction.from(row);
    }
    @RequestMapping(value="/{kind:like|repost}",method={RequestMethod.PUT,RequestMethod.DELETE})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void set(@PathVariable("id") UUID post,@PathVariable("kind") String kind,
             @RequestAttribute("viewer") UUID actor,jakarta.servlet.http.HttpServletRequest request){
        if(tweets.get(post).kind().equals("repost"))throw error(400,"Use original ID");
        boolean desired=request.getMethod().equals("PUT");
        for(int i=0;i<12;i++){
            var previous=read(db,post,actor,kind);
            if(previous.active==desired)return;
            var activity=desired?Uuids.timeBased():previous.activity;
            boolean changed=previous.revision==0
                ?db.query("INSERT INTO current_app.reactions(post_id,kind,stripe,actor,revision,active,activity) VALUES(?,?,?,?,1,true,?) IF NOT EXISTS",
                    post,kind,Graph.stripe(actor),actor,activity).wasApplied()
                :db.query("UPDATE current_app.reactions SET revision=?,active=?,activity=? WHERE post_id=? AND kind=? AND stripe=? AND actor=? IF revision=?",
                    previous.revision+1,desired,activity,post,kind,Graph.stripe(actor),actor,previous.revision).wasApplied();
            if(changed)return;
        }
        throw error(409,"Retry concurrent reaction");
    }
    @Scheduled(fixedDelay=1000)
    void capture()throws Exception{
        for(var row:db.query("SELECT * FROM current_app.reactions")){
            var r=Reaction.from(row);
            events.capture("engagement.v1",r.eventType(),r.entity(),r.revision,
                Map.of("tweet",r.post,"actor",r.actor,"kind",r.kind,"active",r.active,"activity",r.activity));
        }
    }
    // One Redis hash per cluster slot. Each actor holds revision:state. Repair
    // replays a batch then sums the surviving states inside the same script.
    static final String APPLY="""
        local total=tonumber(redis.call('HGET',KEYS[1],'total')) or 0
        for i=2,#ARGV,3 do
          local prev=redis.call('HGET',KEYS[1],ARGV[i]) or '0:0'
          local version,old=string.match(prev,'^(%d+):(%d)$')
          if tonumber(ARGV[i+1])>tonumber(version or 0) then
            total=total+tonumber(ARGV[i+2])-tonumber(old or 0)
            redis.call('HSET',KEYS[1],ARGV[i],ARGV[i+1]..':'..ARGV[i+2])
          end
        end
        if ARGV[1]=='repair' then
          total=0
          local fields=redis.call('HGETALL',KEYS[1])
          for i=1,#fields,2 do
            if fields[i]~='total' and string.sub(fields[i+1],-2)==':1' then total=total+1 end
          end
        end
        redis.call('HSET',KEYS[1],'total',total)
        return total
        """;
    void applyBatch(List<Reaction> batch,boolean repair){
        var args=new ArrayList<String>();
        args.add(repair?"repair":"update");
        for(var r:batch){
            args.add(r.actor.toString());
            args.add(Long.toString(r.revision));
            args.add(r.active?"1":"0");
        }
        var first=batch.getFirst();
        redis.eval(APPLY,List.of(first.key()),args);
        aggregate.remove(first.post);
    }
    // A stale activation may already have an index row. Canonical activity
    // checks hide it immediately and a later sweep retires its projection.
    void repost(Reaction r){
        if(!r.active||tweets.visible(r.post)==null)return;
        tweets.index(r.actor,"author",r.activity);
        tweets.index(r.post,"original",r.activity);
        db.query("INSERT INTO current_app.posts(id,author,kind,parent,body,version,deleted) VALUES(?,?,'repost',?,'',1,false) IF NOT EXISTS",
            r.activity,r.actor,r.post);
    }
    boolean project(Events.Event event){
        var parts=event.entityId().split("/");
        var r=read(db,UUID.fromString(parts[0]),UUID.fromString(parts[1]),parts[2]);
        if(r.revision==0)return true;
        if(r.kind.equals("repost"))repost(r);
        applyBatch(List.of(r),false);
        return true;
    }
    @Scheduled(fixedDelay=12000,initialDelay=3000)
    void reconcile(){
        var groups=new HashMap<String,List<Reaction>>();
        for(var row:db.query("SELECT * FROM current_app.reactions")){
            var r=Reaction.from(row);
            groups.computeIfAbsent(r.key(),k->new ArrayList<>()).add(r);
        }
        try{
            for(var group:groups.values())applyBatch(group,true);
        }catch(JedisException unavailable){System.err.println("Counter repair deferred until Redis is available");}
        aggregate.entrySet().removeIf(entry->entry.getValue().expires<System.currentTimeMillis());
        for(var row:db.query("SELECT * FROM current_app.posts")){
            if(row.getBoolean("deleted")||!"repost".equals(row.getString("kind")))continue;
            var r=read(db,row.getUuid("parent"),row.getUuid("author"),"repost");
            if(!r.active||!r.activity.equals(row.getUuid("id")))
                db.query("UPDATE current_app.posts SET deleted=true,version=2 WHERE id=? IF version=1",row.getUuid("id"));
        }
    }
    long count(UUID post,String kind){
        long total=0;
        try{
            for(int i=0;i<STRIPES;i++){
                String value=redis.hget(stripeKey(post,kind,i),"total");
                if(value!=null)total+=Long.parseLong(value);
            }
        }catch(JedisException unavailable){
            total=0;
            for(int i=0;i<STRIPES;i++)
                for(var row:db.query("SELECT active FROM current_app.reactions WHERE post_id=? AND kind=? AND stripe=?",post,kind,i))
                    if(row.getBoolean("active"))total++;
        }
        return total;
    }
    @GetMapping("/engagement")
    Summary summary(@PathVariable("id") UUID post,@RequestAttribute("viewer") UUID actor){
        tweets.get(post);
        long now=System.currentTimeMillis();
        var totals=aggregate.compute(post,(key,old)->old!=null&&old.expires>now?old:
            new Totals(count(post,"like"),count(post,"repost"),now+1500));
        return new Summary(read(db,post,actor,"like").active,read(db,post,actor,"repost").active,totals.likes,totals.reposts);
    }
}
