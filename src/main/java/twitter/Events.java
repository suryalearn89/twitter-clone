package twitter;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.*;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Component
class Events {
    record Event(UUID eventId,String eventType,String entityId,long entityVersion,
                 String timestamp,int schemaVersion,Map<String,Object> payload){}
    final JdbcTemplate sql;
    final Auth auth;
    final Map<String,Long> captured=new java.util.concurrent.ConcurrentHashMap<>();
    final Store db;
    final ObjectMapper json;
    final KafkaTemplate<String,String> kafka;

    Events(Auth auth,Tweets tweets,Graph graph,Trends trends,ObjectMapper mapper,KafkaTemplate<String,String> kafka){
        this.auth=auth;
        sql=auth.db;
        db=tweets.db;
        json=mapper;
        this.kafka=kafka;
        sql.execute("""
            CREATE TABLE IF NOT EXISTS change_log(
            seq BIGINT AUTO_INCREMENT PRIMARY KEY, eid CHAR(36) UNIQUE, topic VARCHAR(48),
            entity VARCHAR(120), revision BIGINT, envelope TEXT, published DATETIME,
            INDEX(topic,entity,revision), INDEX(published))
            """);
        sql.execute("""
            CREATE TABLE IF NOT EXISTS work_items(
            seq BIGINT AUTO_INCREMENT PRIMARY KEY,eid CHAR(36) UNIQUE,envelope TEXT,
            progress VARCHAR(200),done BOOLEAN DEFAULT FALSE,attempts INT DEFAULT 0,
            available DATETIME DEFAULT CURRENT_TIMESTAMP, INDEX(done,available))
            """);
    }
    @Bean KafkaAdmin.NewTopics topics(){
        return new KafkaAdmin.NewTopics(
            TopicBuilder.name("engagement.v1").partitions(3).replicas(1).build(),
            TopicBuilder.name("tweets.v1").partitions(3).replicas(1).build(),
            TopicBuilder.name("users.v1").partitions(3).replicas(1).build(),
            TopicBuilder.name("projection.dlq").partitions(1).replicas(1).build(),
            TopicBuilder.name("graph.v1").partitions(3).replicas(1).build());
    }
    static UUID eventId(String topic,String key,long version){
        return UUID.nameUUIDFromBytes((topic+"/"+key+"/"+version).getBytes(StandardCharsets.UTF_8));
    }
    void capture(String topic,String type,String key,long version,Map<String,Object> payload)throws Exception{
        String token=topic+"/"+key;
        if(captured.getOrDefault(token,0L)>=version)return;
        var id=eventId(topic,key,version);
        var event=new Event(id,type,key,version,Instant.now().toString(),1,payload);
        sql.update("INSERT INTO change_log(eid,topic,entity,revision,envelope) VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE eid=eid",
            id.toString(),topic,key,version,json.writeValueAsString(event));
        captured.merge(token,version,Math::max);
    }
    @Scheduled(fixedDelay=1500)
    void poll()throws Exception{
        for(var shard:auth.users.shards){
            for(var profile:shard.queryForList("SELECT id,username,display_name,version FROM profiles")){
                String id=(String)profile.get("id");
                long v=(long)profile.get("version");
                if(captured.getOrDefault("users.v1/"+id,0L)>=v)continue;
                if(sql.queryForObject("SELECT COUNT(*) FROM accounts WHERE id=? AND active=true",Integer.class,id)==1)
                    capture("users.v1",v==1?"Activated":"Updated",id,v,Map.of("username",profile.get("username"),"displayName",profile.get("display_name")));
            }
        }
        for(var row:db.query("SELECT * FROM current_app.posts")){
            UUID id=row.getUuid("id");
            long version=row.getLong("version");
            boolean deleted=row.getBoolean("deleted");
            var payload=new HashMap<String,Object>();
            payload.put("authorId",row.getUuid("author"));
            payload.put("kind",row.getString("kind"));
            payload.put("parentId",row.getUuid("parent"));
            payload.put("createdAt",Tweets.time(id));
            if(!deleted){
                payload.put("body",row.getString("body"));
                payload.put("hashtags",Trends.extract(row.getString("body")));
            }
            if(captured.getOrDefault("tweets.v1/"+id,0L)<version)
                db.query("INSERT INTO current_app.hashtags(post_id,revision,tags) VALUES(?,?,?)",id,version,Trends.extract(row.getString("body")));
            capture("tweets.v1",deleted?"Deleted":version==1?"Created":"Updated",id.toString(),version,payload);
        }
        for(var row:db.query("SELECT * FROM current_app.following")){
            var viewer=row.getUuid("viewer");
            var author=row.getUuid("author");
            long generation=row.getLong("generation");
            capture("graph.v1",row.getBoolean("active")?"Followed":"Unfollowed",viewer+"/"+author,generation,
                Map.of("viewer",viewer,"author",author,"generation",generation,"watermark",row.getInstant("changed")));
        }
    }
    @Scheduled(fixedDelay=300)
    void publish()throws Exception{
        var batch=sql.queryForList("""
            SELECT c.* FROM change_log c LEFT JOIN work_items w ON c.eid=w.eid
            WHERE w.eid IS NULL AND (published IS NULL OR published<NOW()-INTERVAL 30 SECOND)
            ORDER BY c.seq LIMIT 64
            """);
        for(var r:batch){
            kafka.send((String)r.get("topic"),(String)r.get("entity"),(String)r.get("envelope")).get(6,TimeUnit.SECONDS);
            sql.update("UPDATE change_log SET published=NOW() WHERE eid=?",r.get("eid"));
        }
    }
    @KafkaListener(topics="engagement.v1",groupId="current.engagement.v1")
    void reactions(String text,Acknowledgment ack)throws Exception{accept(text,ack);}
    @KafkaListener(topics={"tweets.v1","graph.v1","users.v1"},groupId="current.timeline.v1")
    void accept(String text,Acknowledgment ack)throws Exception{
        Event event;
        try{
            event=json.readValue(text,Event.class);
            if(event.schemaVersion()!=1||event.entityId()==null||event.eventId()==null)throw new IllegalArgumentException();
        }catch(Exception invalid){
            kafka.send("projection.dlq",text).get(6,TimeUnit.SECONDS);
            ack.acknowledge();
            return;
        }
        var stored=sql.queryForList("SELECT envelope FROM change_log WHERE eid=?",String.class,event.eventId().toString());
        if(!stored.isEmpty()&&stored.getFirst().equals(text))enqueue(event);
        else kafka.send("projection.dlq",text).get(6,TimeUnit.SECONDS);
        ack.acknowledge();
    }
    void enqueue(Event e)throws Exception{
        sql.update("INSERT INTO work_items(eid,envelope) VALUES(?,?) ON DUPLICATE KEY UPDATE eid=eid",e.eventId().toString(),json.writeValueAsString(e));
    }
}
