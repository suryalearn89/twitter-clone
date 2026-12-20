package twitter;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
class SocialTest {
 @Test void invalidReferences(){
   assertThrows(RuntimeException.class,()->Tweets.validate(new Tweets.Draft("x","quote",null,null)));
   assertThrows(RuntimeException.class,()->Tweets.validate(new Tweets.Draft("x","post",UUID.randomUUID(),null)));
   Tweets.validate(new Tweets.Draft("x","reply",UUID.randomUUID(),null));
 }
 @Test void boundedPagesAndStripes(){
   assertThrows(RuntimeException.class,()->Store.checkLimit(51));
   for(int i=0;i<100;i++){int stripe=Graph.stripe(UUID.randomUUID());assertTrue(stripe>=0&&stripe<16);}
 }
}
