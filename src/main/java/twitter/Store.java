package twitter;

import static twitter.App.*;
import com.datastax.oss.driver.api.core.*;
import com.datastax.oss.driver.api.core.cql.*;
import org.springframework.stereotype.Component;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import jakarta.annotation.PreDestroy;

@Component
class Store {
    final CqlSession session=CqlSession.builder().addContactPoint(new java.net.InetSocketAddress(host("cassandra"),9042)).withLocalDatacenter("datacenter1").build();
    Store(){
        session.execute("CREATE KEYSPACE IF NOT EXISTS current_app WITH replication={'class':'SimpleStrategy','replication_factor':1}");
    }
    @PreDestroy void close(){session.close();}
    ResultSet query(String sql,Object... args){
        if(args.length==0)return session.execute(sql);
        return session.execute(session.prepare(sql).bind(args));
    }
    record Page(List<?> items,String nextCursor){}
    static void checkLimit(int limit){if(limit<1||limit>50)throw error(400,"Invalid limit");}
    static String sign(String scope,String position){
        try{
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret("CURSOR_SECRET").getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            return position+"."+Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal((scope+"|"+position).getBytes(StandardCharsets.UTF_8)));
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    static String decode(String scope,String cursor){
        if(cursor==null)return null;
        var value=cursor.split("[.]",-1)[0];
        if(!MessageDigest.isEqual(sign(scope,value).getBytes(StandardCharsets.UTF_8),cursor.getBytes(StandardCharsets.UTF_8)))throw error(400,"Invalid cursor");
        return value;
    }
}
