package twitter;
import com.datastax.oss.driver.api.core.uuid.Uuids;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
class TimelineTest {
 @Test void stableEventIds(){
    assertEquals(Events.eventId("graph.v1","v/a",1),Events.eventId("graph.v1","v/a",1));
    assertNotEquals(Events.eventId("graph.v1","v/a",1),Events.eventId("graph.v1","v/a",3));
 }
 @Test void chronologicalDedup(){
    var ids=new TreeSet<UUID>(Timeline.ORDER);
    UUID x=Uuids.startOf(100),y=Uuids.startOf(200);
    ids.add(x);ids.add(y);ids.add(x);
    assertEquals(List.of(y,x),List.copyOf(ids));
 }
 @Test void generationIsolation(){
    var v=UUID.randomUUID();
    var a=UUID.randomUUID();
    var old=new Timeline.Edge(v,a,1,null);
    var next=new Timeline.Edge(v,a,3,null);
    assertNotEquals(old.cache(),next.cache());assertNotEquals(old.feed(),next.feed());
 }
}
