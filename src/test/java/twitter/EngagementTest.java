package twitter;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class EngagementTest {
 @Test void counterKeysAreIsolated(){
    var post=UUID.randomUUID();
    var keys=new HashSet<String>();
    for(int stripe=0;stripe<Engagement.STRIPES;stripe++)
        for(String kind:List.of("like","repost"))keys.add(Engagement.stripeKey(post,kind,stripe));
    assertEquals(32,keys.size());
 }
 @Test void undoRetainsPartition(){
    UUID post=UUID.randomUUID(),actor=UUID.randomUUID(),id=UUID.randomUUID();
    var a=new Engagement.Reaction(post,actor,"repost",1,true,id);
    var b=new Engagement.Reaction(post,actor,"repost",2,false,id);
    assertEquals(a.entity(),b.entity());
    assertEquals(a.key(),b.key());
    assertEquals("Reposted",a.eventType());
    assertEquals("Unreposted",b.eventType());
 }
}
