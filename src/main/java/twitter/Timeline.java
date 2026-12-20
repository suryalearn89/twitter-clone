package twitter;

import static twitter.Store.*;
import static twitter.Tweets.*;
import com.datastax.oss.driver.api.core.cql.Row;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;
import java.util.function.Predicate;
import redis.clients.jedis.JedisPooled;

@RestController
@RequestMapping("/api/v1")
class Timeline {
    final Tweets tweets;
    final Store db;
    final JdbcTemplate sql;
    final JedisPooled redis;
    final Events events;
    final Engagement engagement;
    final Notifications notifications;
    final int threshold=Math.max(1,Integer.parseInt(System.getenv().getOrDefault("CELEBRITY_THRESHOLD","3")));
    static final int BATCH=16;
    static final Comparator<UUID> ORDER=Comparator.comparingLong(UUID::timestamp).thenComparing(UUID::toString).reversed();

    Timeline(Tweets tweets,Users users,Events events,Engagement engagement,Notifications notifications){
        this.notifications=notifications;
        this.engagement=engagement;
        this.tweets=tweets;
        this.events=events;
        db=tweets.db;
        sql=events.sql;
        redis=users.cache;
        sql.execute("""
            CREATE TABLE IF NOT EXISTS deliveries(
              seq BIGINT AUTO_INCREMENT PRIMARY KEY, viewer CHAR(36),source_id CHAR(36),
              generation BIGINT,post_id CHAR(36),UNIQUE(viewer,source_id,generation,post_id),INDEX(post_id))
            """);
        sql.execute("CREATE TABLE IF NOT EXISTS celebrities(author CHAR(36) PRIMARY KEY)");
        sql.execute("CREATE TABLE IF NOT EXISTS seeds(viewer CHAR(36),author CHAR(36),generation BIGINT,ids TEXT,PRIMARY KEY(viewer,author,generation))");
    }
    record Edge(UUID viewer,UUID author,long generation,Instant changed){
        String feed(){return "home/"+author+"/"+generation;}
        String cache(){return "current:"+viewer+":"+feed();}
    }
    Edge edge(UUID viewer,UUID author){
        var row=db.query("SELECT * FROM current_app.following WHERE viewer=? AND stripe=? AND author=?",viewer,Graph.stripe(author),author).one();
        return row==null||!row.getBoolean("active")?null:edge(row);
    }
    Edge edge(Row row){return new Edge(row.getUuid("viewer"),row.getUuid("author"),row.getLong("generation"),row.getInstant("changed"));}
    boolean celebrity(UUID author){
        return sql.queryForObject("SELECT COUNT(*) FROM celebrities WHERE author=?",Integer.class,author.toString())>0;
    }
    List<Edge> followers(UUID author){
        var result=new ArrayList<Edge>();
        if(celebrity(author))return result;
        for(int stripe=0;stripe<16;stripe++){
            for(var row:db.query("SELECT viewer FROM current_app.followers WHERE author=? AND stripe=?",author,stripe)){
                var e=edge(row.getUuid("viewer"),author);
                if(e!=null)result.add(e);
                if(result.size()>=threshold){
                    sql.update("INSERT IGNORE INTO celebrities VALUES(?)",author.toString());
                    return List.of();
                }
            }
        }
        return result;
    }
    static LocalDate day(UUID id){return time(id).atZone(ZoneOffset.UTC).toLocalDate();}
    // Feed indexes are newest first. Stop as soon as the caller has enough visible candidates.
    void scan(UUID owner,String feed,UUID before,Predicate<UUID> visit){
        LocalDate start=before==null?LocalDate.of(9999,12,31):day(before);
        for(var d:db.query("SELECT bucket FROM current_app.days WHERE owner=? AND feed=? AND bucket<=?",owner,feed,start)){
            LocalDate date=d.getLocalDate("bucket");
            UUID bound=before!=null&&date.equals(start)?before:Uuids.endOf(date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()-1);
            for(var r:db.query("SELECT id FROM current_app.feed_entries WHERE owner=? AND feed=? AND bucket=? AND id<?",owner,feed,date,bound)){
                if(!visit.test(r.getUuid("id")))return;
            }
        }
    }
    void unindex(UUID owner,String feed,UUID id){
        db.query("DELETE FROM current_app.feed_entries WHERE owner=? AND feed=? AND bucket=? AND id=?",owner,feed,day(id),id);
    }
    void deliver(Edge e,UUID id){
        sql.update("INSERT IGNORE INTO deliveries(viewer,source_id,generation,post_id) VALUES(?,?,?,?)",
            e.viewer.toString(),e.author.toString(),e.generation,id.toString());
        tweets.index(e.viewer,e.feed(),id);
        try{
            redis.zadd(e.cache(),id.timestamp()/10000d,id.toString());
            redis.zremrangeByRank(e.cache(),0,-101);
            redis.expire(e.cache(),3600);
        }catch(RuntimeException ignored){}
    }
    boolean clean(String where,Object... args){
        var rows=sql.queryForList("SELECT * FROM deliveries WHERE "+where+" ORDER BY seq LIMIT "+BATCH,args);
        for(var row:rows){
            var e=new Edge(UUID.fromString((String)row.get("viewer")),UUID.fromString((String)row.get("source_id")),(long)row.get("generation"),null);
            var id=UUID.fromString((String)row.get("post_id"));
            unindex(e.viewer,e.feed(),id);
            try{redis.zrem(e.cache(),id.toString());}catch(RuntimeException ignored){}
            sql.update("DELETE FROM deliveries WHERE seq=?",row.get("seq"));
        }
        return rows.size()<BATCH;
    }
    List<UUID> seed(Edge e){
        var saved=sql.queryForList("SELECT ids FROM seeds WHERE viewer=? AND author=? AND generation=?",String.class,
            e.viewer.toString(),e.author.toString(),e.generation);
        if(!saved.isEmpty())return Arrays.stream(saved.getFirst().split(",")).filter(x->!x.isBlank()).map(UUID::fromString).toList();
        List<UUID> ids=new ArrayList<>();
        scan(e.author,"author",Uuids.endOf(e.changed.toEpochMilli()),id->{
            if(tweets.visible(id)!=null)ids.add(id);
            return ids.size()<10;
        });
        sql.update("INSERT IGNORE INTO seeds VALUES(?,?,?,?)",e.viewer.toString(),e.author.toString(),e.generation,
            String.join(",",ids.stream().map(UUID::toString).toList()));
        return ids;
    }
    boolean graph(Events.Event event){
        var key=event.entityId().split("/");
        var viewer=UUID.fromString(key[0]);
        var author=UUID.fromString(key[1]);
        if(!clean("viewer=? AND source_id=? AND generation<?",key[0],key[1],event.entityVersion()))return false;
        sql.update("DELETE FROM seeds WHERE viewer=? AND author=? AND generation<?",key[0],key[1],event.entityVersion());
        var e=edge(viewer,author);
        if(e!=null&&e.generation==event.entityVersion()){
            followers(author);
            seed(e).forEach(id->deliver(e,id));
            if(!celebrity(author))scan(author,"author",null,id->{
                if(!time(id).isAfter(e.changed))return false;
                if(tweets.visible(id)!=null)deliver(e,id);
                return true;
            });
        }
        return true;
    }
    void tombstone(UUID id,Row row){
        if(row.getBoolean("deleted"))return;
        long version=row.getLong("version");
        if(!db.query("UPDATE current_app.posts SET deleted=true,body='',version=? WHERE id=? IF version=?",version+1,id,version).wasApplied())
            throw new IllegalStateException("Retry concurrent delete");
    }
    boolean cascade(UUID id,Row row){
        unindex(row.getUuid("author"),"author",id);
        if(row.getUuid("parent")!=null)unindex(row.getUuid("parent"),"original",id);
        if(!clean("post_id=?",id.toString()))return false;
        var children=new ArrayList<UUID>();
        scan(id,"original",null,child->{children.add(child);return children.size()<BATCH;});
        for(var child:children){
            var r=db.query("SELECT * FROM current_app.posts WHERE id=?",child).one();
            if(r!=null)tombstone(child,r);
            unindex(id,"original",child);
        }
        return children.size()<BATCH;
    }
    boolean apply(Events.Event event){
        notifications.project(event);
        if(event.payload().containsKey("activity"))return engagement.project(event);
        if(event.payload().containsKey("username")){
            try{redis.del("twitter:profile:"+event.entityId());}catch(RuntimeException ignored){}
            return true;
        }
        if(event.entityId().contains("/"))return graph(event);
        UUID id=UUID.fromString(event.entityId());
        var r=db.query("SELECT * FROM current_app.posts WHERE id=?",id).one();
        if(r==null)return true;
        if(r.getBoolean("deleted"))return cascade(id,r);
        if(tweets.visible(id)==null){tombstone(id,r);return true;}
        for(var e:followers(r.getUuid("author")))if(time(id).isAfter(e.changed))deliver(e,id);
        return true;
    }
    @Scheduled(fixedDelay=150)
    void work(){
        for(var row:sql.queryForList("SELECT seq,envelope FROM work_items WHERE done=false AND available<=NOW() ORDER BY seq LIMIT 16")){
            try{
                boolean done=apply(events.json.readValue((String)row.get("envelope"),Events.Event.class));
                sql.update("UPDATE work_items SET done=?,attempts=0 WHERE seq=?",done,row.get("seq"));
            }catch(Exception ex){
                sql.update("UPDATE work_items SET available=TIMESTAMPADD(SECOND,LEAST(60,POW(2,LEAST(attempts,6))),NOW()),attempts=attempts+1 WHERE seq=?",row.get("seq"));
                System.err.println("Retrying projection "+row.get("seq")+" "+ex);
            }
        }
    }
    void collect(Map<UUID,Post> result,UUID owner,String feed,UUID before,int limit,Instant floor){
        int[] count={0};
        scan(owner,feed,before,id->{
            if(floor!=null&&!time(id).isAfter(floor))return false;
            var p=tweets.visible(id);
            if(p!=null){result.put(id,p);count[0]++;}
            return count[0]<limit;
        });
    }
    @GetMapping("/home")
    Page home(@RequestAttribute("viewer") UUID viewer,@RequestParam(name="limit",defaultValue="20") int limit,
              @RequestParam(name="cursor",required=false) String cursor){
        checkLimit(limit);
        String scope="home/"+viewer,value=decode(scope,cursor);
        UUID before=value==null?null:UUID.fromString(value);
        Map<UUID,Post> result=new TreeMap<>(ORDER);
        collect(result,viewer,"author",before,limit+1,null);
        for(int stripe=0;stripe<16;stripe++){
            for(var row:db.query("SELECT * FROM current_app.following WHERE viewer=? AND stripe=?",viewer,stripe)){
                if(!row.getBoolean("active"))continue;
                var e=edge(row);
                Map<UUID,Post> source=new HashMap<>();
                if(before==null)try{
                    for(String raw:redis.zrevrange(e.cache(),0,limit)){
                        var id=UUID.fromString(raw);
                        var p=tweets.visible(id);
                        if(p!=null&&p.authorId().equals(e.author))source.put(id,p);
                    }
                }catch(RuntimeException ignored){}
                // A partial cache may have gaps after a Redis restart. Verify the frontier against Cassandra.
                collect(source,viewer,e.feed(),before,limit+1,null);
                if(celebrity(e.author))collect(source,e.author,"author",before,limit+1,e.changed);
                if(e.equals(edge(viewer,e.author)))result.putAll(source);
            }
        }
        var posts=result.values().stream().limit(limit).toList();
        return new Page(posts,result.size()>limit?sign(scope,posts.getLast().id().toString()):null);
    }
}
