package twitter;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class SearchTest {
 @Test void exactTag(){assertEquals("#café",Search.tag("＃CAFÉ"));assertThrows(RuntimeException.class,()->Search.tag("two tags"));}
 @Test void peopleWhitelist(){
    var e=new Events.Event(UUID.randomUUID(),"Updated","id",2,"now",1,Map.of("displayName","A","username","alice","email","secret","bio","secret"));
    assertEquals(Set.of("username","displayName","category","deleted","revision","id"),Search.document(e,true).keySet());
 }
 @Test void deletedTextNeverIndexed(){
    var e=new Events.Event(UUID.randomUUID(),"Deleted","id",3,"now",1,Map.of("body","hidden"));
    var doc=Search.document(e,false);
    assertEquals(true,doc.get("deleted"));assertFalse(doc.containsKey("body"));
 }
}
