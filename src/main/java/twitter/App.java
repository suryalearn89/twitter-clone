package twitter;

import com.zaxxer.hikari.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.*;
import java.util.*;
import java.time.*;

@SpringBootApplication(exclude=DataSourceAutoConfiguration.class)
@EnableScheduling
@RestController
public class App {
    public static void main(String[] args) {
        var app = new SpringApplication(App.class);
        app.setDefaultProperties(Map.of("server.address",host("0.0.0.0"),"spring.jackson.deserialization.fail-on-unknown-properties","true"));
        app.run(args);
    }
    @GetMapping("/health") public String health(){return "ok";}
    static String host(String service){return System.getenv("CONTAINERIZED")==null?"127.0.0.1":service;}
    static String secret(String key){return Objects.requireNonNull(System.getenv(key),key);}
    static JdbcTemplate pool(int port,String db){
        var c=new HikariConfig();
        c.setJdbcUrl("jdbc:mysql://"+host(db)+":"+(System.getenv("CONTAINERIZED")==null?port:3306)+"/"+db+"?allowPublicKeyRetrieval=true&sslMode=DISABLED&socketTimeout=3000");
        c.setUsername("root");
        c.setPassword(secret("MYSQL_PASSWORD"));
        c.setMaximumPoolSize(6);
        c.setConnectionTimeout(3000);
        return new JdbcTemplate(new HikariDataSource(c));
    }
    static ResponseStatusException error(int status,String reason){
        return new ResponseStatusException(HttpStatus.valueOf(status),reason);
    }
    static String valid(String s,int min,int max){
        if(s==null||s.strip().length()<min||s.length()>max) throw error(400,"Invalid field length");
        return s.strip();
    }
    static String uuid(String id){
        try{return UUID.fromString(id).toString();}catch(Exception e){throw error(400,"Invalid ID");}
    }
    record ProfileData(String id,String username,String displayName,String bio,long version){}
    record Placement(String id,String username,String displayName,int shard){}
    record Edit(String displayName,String bio){}
}

@RestControllerAdvice
class Errors {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> known(ResponseStatusException e){
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message",e.getReason(),"code",e.getStatusCode().value(),"requestId",UUID.randomUUID()));
    }
    @ExceptionHandler({org.springframework.dao.DataAccessException.class,com.datastax.oss.driver.api.core.DriverException.class})
    ResponseEntity<?> unavailable(Exception e){return known(App.error(503,"Storage or service unavailable"));}
}
