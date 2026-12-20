package twitter;

import static twitter.App.*;
import org.springframework.jdbc.core.JdbcTemplate;

import redis.clients.jedis.JedisPooled;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;

@org.springframework.stereotype.Service
class Users {
    final JdbcTemplate[] shards={pool(3307,"shard0"),pool(3308,"shard1")};
    final JedisPooled cache=new JedisPooled(host("redis"),6379);
    final ObjectMapper json=new ObjectMapper();
    Users(){
        for(var db:shards) db.execute("""
            CREATE TABLE IF NOT EXISTS profiles(
              id CHAR(36) PRIMARY KEY, username VARCHAR(30) NOT NULL,
              display_name VARCHAR(80) NOT NULL, bio VARCHAR(250) DEFAULT '',
              version BIGINT DEFAULT 1, INDEX(username))
            """);
    }
    ProfileData provision(Placement p){
        shards[p.shard()].update("INSERT INTO profiles(id,username,display_name) VALUES(?,?,?) ON DUPLICATE KEY UPDATE id=id",
            p.id(),p.username(),p.displayName());
        var result=read(p.shard(),p.id());
        if(!result.username().equals(p.username()))throw error(409,"Placement conflict");
        return result;
    }
    ProfileData read(int shard,String id){
        return shards[shard].queryForObject("SELECT * FROM profiles WHERE id=?",
            (r,i)->new ProfileData(id,r.getString("username"),r.getString("display_name"),r.getString("bio"),r.getLong("version")),id);
    }
    ProfileData get(int shard,String id){
        var key="twitter:profile:"+id;
        try{
            var value=cache.get(key);
            if(value!=null)return json.readValue(value,ProfileData.class);
        }catch(Exception ignored){}
        var profile=read(shard,id);
        try{cache.setex(key,30,json.writeValueAsString(profile));}catch(Exception ignored){}
        return profile;
    }
    ProfileData update(int shard,String id,long version,Edit edit){
        if(shards[shard].update("UPDATE profiles SET display_name=?,bio=?,version=version+1 WHERE id=? AND version=?",
            valid(edit.displayName(),1,80),valid(edit.bio(),0,250),id,version)==0)throw error(412,"Profile changed");
        try{cache.del("twitter:profile:"+id);}catch(Exception ignored){}
        return read(shard,id);
    }
}
