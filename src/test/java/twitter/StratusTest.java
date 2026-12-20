package twitter;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class StratusTest {
 @Test void indiaDevelopmentSigningWithoutNetwork(){
    for(String method:java.util.List.of("GET","PUT")){
        var request=ObjectsApi.Stratus.signingRequest("https://api.catalyst.zoho.in/baas/v1/project/123",
            "example-bucket","Development","456","test-only","staging/example",method);
        assertEquals(method,request.method());
        assertEquals("api.catalyst.zoho.in",request.uri().getHost());
        assertEquals("/baas/v1/project/123/bucket/object/signed-url",request.uri().getPath());
        assertEquals("bucket_name=example-bucket&object_key=staging%2Fexample&expiry_in_seconds=300",request.uri().getRawQuery());
        assertEquals("Development",request.headers().firstValue("Environment").orElseThrow());
        assertEquals("456",request.headers().firstValue("CATALYST-ORG").orElseThrow());
        assertEquals("Zoho-oauthtoken test-only",request.headers().firstValue("Authorization").orElseThrow());
    }
 }
 @Test void rejectObjectHostAsSigningApi(){
    assertThrows(IllegalArgumentException.class,()->ObjectsApi.Stratus.signingRequest(
        "https://example-bucket-development.zohostratus.in","example-bucket","Development",null,"test-only","test","GET"));
 }

 @Test void onlyDevelopmentAndRenewEarly(){
    assertTrue(ObjectsApi.Stratus.allowed(java.net.URI.create("https://example-bucket-development.zohostratus.in/example"),"example-bucket"));
    assertFalse(ObjectsApi.Stratus.allowed(java.net.URI.create("https://example-bucket.zohostratus.in/example"),"example-bucket"));
    assertFalse(ObjectsApi.Stratus.allowed(java.net.URI.create("https://example-bucket-development.zohostratus.in.external.org/"),"example-bucket"));
    assertEquals(3480,ObjectsApi.Stratus.lifetime(3600));
 }
}
