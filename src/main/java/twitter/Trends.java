package twitter;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import redis.clients.jedis.JedisPooled;
import java.text.Normalizer;
import java.time.Instant;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import java.util.*;
import java.util.regex.Pattern;

@RestController
class Trends {
    static final Pattern HASHTAG=Pattern.compile("(?<![\\p{L}\\p{N}_])#[\\p{L}\\p{N}_][\\p{L}\\p{N}\\p{M}_]*");
    static Set<String> extract(String body){
        var matcher=HASHTAG.matcher(Normalizer.normalize(body,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT));
        Set<String> result=new TreeSet<>();
        while(matcher.find())result.add(matcher.group());
        return result;
    }
    record Tag(String tag,long count){}
    static List<Tag> rank(Collection<Map<String,Long>> stripes){
        var totals=new HashMap<String,Long>();
        for(var shard:stripes)shard.forEach((tag,n)->totals.merge(tag,n,Long::sum));
        var order=Comparator.comparingLong(Tag::count).reversed().thenComparing(Tag::tag);
        var heap=new PriorityQueue<>(order.reversed());
        totals.forEach((tag,n)->{heap.add(new Tag(tag,n));if(heap.size()>10)heap.poll();});
        return heap.stream().sorted(order).toList();
    }
    static final long BUCKET_SECONDS=Duration.ofMinutes(5).toSeconds();
    record Window(Duration duration){
        Window {
            if(duration.isNegative() || duration.isZero() || duration.compareTo(Duration.ofDays(1))>0
                || duration.getNano()!=0 || duration.toSeconds()%BUCKET_SECONDS!=0)
                throw new IllegalArgumentException("twitter.trends.window must be a multiple of 5m from 5m through 24h");
        }
        long buckets(){return duration.toSeconds()/BUCKET_SECONDS;}
        long ttl(){return duration.toSeconds()+BUCKET_SECONDS;}
        boolean included(long bucket,long now){return bucket<=now && bucket>now-buckets();}
    }
    final Window window;
    static final String REPLACE="""
        redis.call('DEL',KEYS[1])
        for i=2,#ARGV,2 do redis.call('ZINCRBY',KEYS[1],ARGV[i],ARGV[i+1]) end
        redis.call('EXPIRE',KEYS[1],ARGV[1])
        return redis.call('ZRANGE',KEYS[1],0,-1,'WITHSCORES')
        """;
    final Tweets tweets;
    final JedisPooled redis;
    volatile List<Tag> ranking=List.of();
    final Set<String> previous=new HashSet<>();
    Trends(Tweets tweets,Users users,@Value("${twitter.trends.window}") Duration duration){
        window=new Window(duration);
        this.tweets=tweets;redis=users.cache;
        tweets.db.query("CREATE TABLE IF NOT EXISTS current_app.hashtags(post_id timeuuid PRIMARY KEY,revision bigint,tags set<text>)");
    }
    @Scheduled(fixedDelay=5000)
    void refresh(){
        var groups=new HashMap<String,Map<String,Long>>();
        long now=Instant.now().getEpochSecond()/BUCKET_SECONDS;
        for(var row:tweets.db.query("SELECT * FROM current_app.posts")){
            var id=row.getUuid("id");
            long bucket=Tweets.time(id).getEpochSecond()/BUCKET_SECONDS;
            if(!window.included(bucket,now)||"repost".equals(row.getString("kind")))continue;
            var tags=extract(row.getString("body"));
            if(tags.isEmpty()||tweets.visible(id)==null)continue;
            String key="current:trends:{"+Graph.stripe(id)+"}:"+bucket;
            var counts=groups.computeIfAbsent(key,k->new HashMap<>());
            tags.forEach(t->counts.merge(t,1L,Long::sum));
        }
        var all=new ArrayList<Map<String,Long>>();
        try{
            for(String key:previous)if(!groups.containsKey(key))redis.del(key);
            for(var entry:groups.entrySet()){
                var args=new ArrayList<String>();
                args.add(Long.toString(window.ttl()));
                entry.getValue().forEach((tag,n)->{args.add(n.toString());args.add(tag);});
                var values=(List<?>)redis.eval(REPLACE,List.of(entry.getKey()),args);
                var scores=new HashMap<String,Long>();
                for(int i=0;i<values.size();i+=2)scores.put(values.get(i).toString(),Long.parseLong(values.get(i+1).toString()));
                all.add(scores);
            }
            previous.clear();previous.addAll(groups.keySet());
            ranking=rank(all);
        }catch(redis.clients.jedis.exceptions.JedisException unavailable){ranking=rank(groups.values());}
    }
    @GetMapping("/api/v1/trends") ResponseEntity<List<Tag>> trends(){
        return ResponseEntity.ok().header("X-Trends-Window-Seconds",Long.toString(window.duration().toSeconds())).body(ranking);
    }
}
