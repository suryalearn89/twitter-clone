package twitter;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MediaKeysTest {
    final UUID owner=UUID.randomUUID(),id=UUID.randomUUID();
    Media.Keys keys(int version,String state){
        return Media.Keys.persisted(Map.of("owner",owner.toString(),"id",id.toString(),
            "layout_version",version,"status",state));
    }
    @Test void legacyAcrossWorkerStates(){
        for(String state:List.of("pending","processing","ready")){
            var k=keys(1,state);
            assertEquals("staging/"+id,k.staging());
            assertEquals("ready/"+id,k.ready());
            assertEquals("thumb/"+id,k.thumbnail());
        }
    }
    @Test void storedOwnerScopesEachKey(){
        var k=keys(2,"processing");
        var prefix="users/"+owner+"/";
        assertEquals(prefix+"staging/"+id,k.staging());
        assertEquals(prefix+"ready/"+id,k.ready());
        assertEquals(prefix+"thumb/"+id,k.thumbnail());
        assertNotEquals(k.ready(),new Media.Keys(UUID.randomUUID(),id,2).ready());
    }
    @Test void noGuessingUnknownLayouts(){
        assertThrows(IllegalStateException.class,()->keys(3,"ready").ready());
    }
}
