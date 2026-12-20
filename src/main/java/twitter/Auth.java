package twitter;

import static twitter.App.*;
import com.auth0.jwt.*;
import com.auth0.jwt.algorithms.Algorithm;
import org.springframework.dao.*;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicInteger;

@RestController
class Auth {
    final org.springframework.jdbc.core.JdbcTemplate db=pool(13306,"registry");
    final Argon2PasswordEncoder passwords=Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    final Algorithm algorithm=Algorithm.HMAC256(secret("JWT_SECRET"));
    final JWTVerifier verifier=JWT.require(algorithm).withIssuer("twitter").withAudience("local").build();
    final Users users;
    Auth(Users users){
        this.users=users;
        db.execute("CREATE TABLE IF NOT EXISTS routes(bucket INT PRIMARY KEY, shard INT NOT NULL)");
        db.update("INSERT IGNORE INTO routes VALUES(0,0),(1,1)");
        db.execute("""
          CREATE TABLE IF NOT EXISTS accounts(
            id CHAR(36) PRIMARY KEY, username VARCHAR(30) COLLATE utf8mb4_bin UNIQUE NOT NULL,
            email VARCHAR(254) COLLATE utf8mb4_bin UNIQUE NOT NULL, display_name VARCHAR(80),
            password_hash VARCHAR(255), request_id CHAR(36) UNIQUE, shard INT, active BOOLEAN DEFAULT FALSE,
            INDEX(active,id)) CHARACTER SET utf8mb4
          """);
        db.execute("CREATE TABLE IF NOT EXISTS sessions(sid CHAR(36) PRIMARY KEY, user_id CHAR(36), issued BIGINT, expires BIGINT, revoked BOOLEAN DEFAULT FALSE, INDEX(user_id,expires))");
    }
    record Signup(String username,String email,String password,String displayName){}
    record Login(String usernameOrEmail,String password){}
    static String normalize(String s){return valid(s,1,254).toLowerCase(Locale.ROOT);}
    static String password(String p){
        if(p==null||p.length()<10||p.length()>128)throw error(400,"Use 10–128 password characters");
        return p;
    }
    @PostMapping("/api/v1/users")
    ResponseEntity<?> register(@RequestBody Signup input,@RequestHeader("Idempotency-Key") UUID request){
        String name=normalize(input.username()), email=normalize(input.email()), display=valid(input.displayName(),1,80);
        if(!name.matches("[a-z0-9_]{3,30}")||!email.matches("[^ @]+@[^ @]+[.][^ @]+"))throw error(400,"Invalid username or email");
        String id=UUID.randomUUID().toString();
        int shard=db.queryForObject("SELECT shard FROM routes WHERE bucket=?",Integer.class,Math.floorMod(id.hashCode(),2));
        try{
            db.update("INSERT INTO accounts(id,username,email,display_name,password_hash,request_id,shard) VALUES(?,?,?,?,?,?,?)",
                id,name,email,display,passwords.encode(password(input.password())),request.toString(),shard);
        }catch(DuplicateKeyException duplicate){
            var rows=db.queryForList("SELECT * FROM accounts WHERE request_id=?",request.toString());
            if(rows.isEmpty())throw error(409,"Username or email taken");
            var row=rows.getFirst();
            if(!name.equals(row.get("username"))||!email.equals(row.get("email"))||!display.equals(row.get("display_name"))
               ||!passwords.matches(input.password(),(String)row.get("password_hash")))throw error(409,"Key reused");
            id=(String)row.get("id");shard=(int)row.get("shard");
        }
        try{return ResponseEntity.status(201).body(activate(new Placement(id,name,display,shard)));}
        catch(DataAccessException e){return ResponseEntity.accepted().body(Map.of("requestId",request));}
    }
    ProfileData activate(Placement p){
        var result=users.provision(p);
        db.update("UPDATE accounts SET active=true WHERE id=? AND active=false",p.id());
        return result;
    }
    @Scheduled(fixedDelay=10000)
    void repair(){
        var pending=db.query("SELECT * FROM accounts WHERE active=false LIMIT 100",
            (r,i)->new Placement(r.getString("id"),r.getString("username"),r.getString("display_name"),r.getInt("shard")));
        for(var p:pending)try{activate(p);}catch(RuntimeException e){System.err.println("Pending activation "+p.id());}
    }
    static long expiry(long issued){return issued+259200;}
    static ResponseCookie cookie(String token,long age){
        return ResponseCookie.from("session",token).path("/").httpOnly(true).sameSite("Strict").maxAge(age).build();
    }
    @PostMapping("/api/v1/sessions")
    ResponseEntity<?> login(@RequestBody Login input){
        String key=normalize(input.usernameOrEmail());
        var rows=db.queryForList("SELECT id,password_hash FROM accounts WHERE active=true AND (username=? OR email=?)",key,key);
        if(rows.isEmpty()||!passwords.matches(password(input.password()),(String)rows.getFirst().get("password_hash")))throw error(401,"Invalid login");
        String id=(String)rows.getFirst().get("id"),sid=UUID.randomUUID().toString();
        long now=Instant.now().getEpochSecond(),end=expiry(now);
        String token=JWT.create().withSubject(id).withIssuer("twitter").withAudience("local").withClaim("sid",sid)
            .withIssuedAt(Instant.ofEpochSecond(now)).withExpiresAt(Instant.ofEpochSecond(end)).sign(algorithm);
        db.update("INSERT INTO sessions(sid,user_id,issued,expires) VALUES(?,?,?,?)",sid,id,now,end);
        return ResponseEntity.ok().header("Set-Cookie",cookie(token,end-now).toString()).body(Map.of("userId",id,"expiresAt",Instant.ofEpochSecond(end)));
    }
    void authenticate(HttpServletRequest req){
        for(var cookie:Optional.ofNullable(req.getCookies()).orElse(new Cookie[0])){
            if(!cookie.getName().equals("session"))continue;
            var jwt=verifier.verify(cookie.getValue());
            var sid=jwt.getClaim("sid").asString();
            if(db.queryForObject("SELECT COUNT(*) FROM sessions WHERE sid=? AND user_id=? AND revoked=false AND expires>UNIX_TIMESTAMP()",Integer.class,sid,jwt.getSubject())==1){
                req.setAttribute("viewer",jwt.getSubject());req.setAttribute("sid",sid);return;
            }
        }
        throw error(401,"Login required");
    }
    @DeleteMapping("/api/v1/sessions/current")
    ResponseEntity<Void> logout(@RequestAttribute String sid){
        db.update("UPDATE sessions SET revoked=true WHERE sid=?",sid);
        return ResponseEntity.noContent().header("Set-Cookie",cookie("",0).toString()).build();
    }
    @GetMapping("/api/v1/lookup/{handle}")
    ProfileData lookup(@PathVariable String handle,@RequestAttribute String viewer){
        var ids=db.queryForList("SELECT id FROM accounts WHERE username=? AND active=true",String.class,normalize(handle));
        if(ids.isEmpty())throw error(404,"Unknown username");
        return get(ids.getFirst(),viewer);
    }
    int placement(String id){
        var shards=db.queryForList("SELECT shard FROM accounts WHERE id=? AND active=true",Integer.class,uuid(id));
        if(shards.isEmpty())throw error(404,"Profile unavailable");
        return shards.getFirst();
    }
    @GetMapping("/api/v1/users/{id}")
    ProfileData get(@PathVariable String id,@RequestAttribute String viewer){
        String target=id.equals("me")?viewer:uuid(id);
        return users.get(placement(target),target);
    }
    @PatchMapping("/api/v1/users/me")
    ProfileData edit(@RequestAttribute String viewer,@RequestHeader("If-Match") long version,@RequestBody Edit edit){
        return users.update(placement(viewer),viewer,version,edit);
    }
}

@Component
class Guard extends OncePerRequestFilter {
    final Auth auth;
    final AtomicInteger count=new AtomicInteger();
    Guard(Auth auth){this.auth=auth;}
    @Scheduled(fixedRate=60000)void reset(){count.set(0);}
    protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)throws IOException,ServletException{
        var uri=req.getRequestURI();
        if(!(uri.equals("/")||uri.equals("/index.html")||uri.equals("/health")||uri.matches("/assets/[a-zA-Z0-9_.-]+")) ){
            res.setHeader("Cache-Control","no-store");
            if(count.incrementAndGet()>600){res.sendError(429);return;}
            if(!req.getMethod().equals("GET")&&!"1".equals(req.getHeader("X-CSRF"))){res.sendError(403);return;}
            if(!(req.getMethod().equals("POST")&&Set.of("/api/v1/users","/api/v1/sessions").contains(uri))){
                try{auth.authenticate(req);}
                catch(DataAccessException e){res.sendError(503);return;}
                catch(RuntimeException e){res.sendError(401);return;}
            }
        }
        chain.doFilter(req,res);
    }
}
