package twitter;

import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.Set;
import com.fasterxml.jackson.databind.ObjectMapper;
import static twitter.App.*;

interface ObjectsApi {
    String grant(String key,String method,boolean browser)throws Exception;
    default void discard(String key)throws Exception{}
    class Stratus implements ObjectsApi {
        final HttpClient client=HttpClient.newHttpClient();
        static HttpRequest signingRequest(String project,String bucket,String environment,String org,
                                          String token,String key,String method){
            if(!Set.of("Development","Production").contains(environment))throw new IllegalArgumentException("Bad environment");
            if(!Set.of("GET","PUT").contains(method))throw new IllegalArgumentException("Bad grant method");
            URI base=URI.create(project);
            if(!"https".equals(base.getScheme())||base.getHost()==null||!base.getPath().matches("/baas/v1/project/[0-9]+"))
                throw new IllegalArgumentException("Expected HTTPS project root ending in numeric project ID");
            String url=project+"/bucket/object/signed-url?bucket_name="+
                URLEncoder.encode(bucket,java.nio.charset.StandardCharsets.UTF_8)+"&object_key="+
                URLEncoder.encode(key,java.nio.charset.StandardCharsets.UTF_8)+"&expiry_in_seconds=300";
            var builder=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("Environment",environment).header("Authorization","Zoho-oauthtoken "+token);
            if(org!=null&&!org.isBlank())builder.header("CATALYST-ORG",org);
            return builder.method(method,HttpRequest.BodyPublishers.noBody()).build();
        }
        private String access;
        private long renewAt;
        static long lifetime(long seconds){return Math.max(1,seconds-Math.min(120,seconds/5));}
        synchronized String access(String rejected)throws Exception{
            if(access!=null&&!access.equals(rejected)&&System.currentTimeMillis()<renewAt)return access;
            var credentials=new java.util.Properties();
            try(var input=Files.newInputStream(Path.of(secret("STRATUS_OAUTH_FILE")))){credentials.load(input);}
            var fields=new StringBuilder("grant_type=refresh_token");
            for(String key:java.util.List.of("client_id","client_secret","refresh_token")){
                String value=credentials.getProperty("STRATUS_"+key.toUpperCase(java.util.Locale.ROOT));
                fields.append("&").append(key).append("=").append(URLEncoder.encode(value,java.nio.charset.StandardCharsets.UTF_8));
            }
            var req=HttpRequest.newBuilder(URI.create("https://accounts.zoho.in/oauth/v2/token"))
                .timeout(Duration.ofSeconds(15)).header("Content-Type","application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(fields.toString())).build();
            var res=client.send(req,HttpResponse.BodyHandlers.ofString());
            var response=new ObjectMapper().readTree(res.body());
            if(res.statusCode()!=200||!response.hasNonNull("access_token"))throw new IllegalStateException("OAuth renewal failed");
            access=response.get("access_token").asText();
            renewAt=System.currentTimeMillis()+1000*lifetime(response.path("expires_in").asLong(3600));
            return access;
        }
        static boolean allowed(URI uri,String bucket){
            return "https".equals(uri.getScheme())&&(bucket+"-development.zohostratus.in").equals(uri.getHost())
                &&uri.getUserInfo()==null&&uri.getPort()==-1;
        }
        public String grant(String key,String method,boolean browser)throws Exception{
            String project=secret("STRATUS_PROJECT_API"),bucket=secret("STRATUS_BUCKET");
            if(!project.matches("https://api[.]catalyst[.]zoho[.]in/baas/v1/project/[0-9]+")
                ||!bucket.matches("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]")||!"Development".equals(secret("STRATUS_ENVIRONMENT")))
                throw new IllegalStateException("Unexpected Stratus target");
            String rejected=null;
            for(int attempt=0;attempt<2;attempt++){
                var token=access(rejected);
                var request=signingRequest(project,bucket,"Development",System.getenv("STRATUS_ORG_ID"),token,key,method);
                var result=client.send(request,HttpResponse.BodyHandlers.ofString());
                if(result.statusCode()==401){rejected=token;continue;}
                if(result.statusCode()/100!=2)throw new IllegalStateException("Signing failed");
                var signed=new ObjectMapper().readTree(result.body()).path("data").path("signature").asText();
                if(!allowed(URI.create(signed),bucket))throw new IllegalStateException("Unexpected object origin");
                return signed;
            }
            throw new IllegalStateException("Stratus authorization failed");
        }
    }
}
