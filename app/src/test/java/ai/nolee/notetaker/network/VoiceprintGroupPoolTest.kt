package ai.nolee.notetaker.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceprintGroupPoolTest {
    @Test fun createsFiveProviderSafeGroups(){
        assertEquals(listOf("nolee_wear","nolee_wear_two","nolee_wear_three","nolee_wear_four","nolee_wear_five"),VoiceprintGroupPool.groups("nolee_wear"))
    }

    @Test fun fillsExistingGroupsBeforeCreatingTheNextShard(){
        val existing=setOf("nolee_wear","nolee_wear_two")
        assertEquals("nolee_wear_two",VoiceprintGroupPool.enrollmentGroup("nolee_wear",existing,mapOf("nolee_wear" to 20,"nolee_wear_two" to 19)))
        assertEquals("nolee_wear_three",VoiceprintGroupPool.enrollmentGroup("nolee_wear",existing,mapOf("nolee_wear" to 20,"nolee_wear_two" to 20)))
    }

    @Test fun reportsFullAtOneHundred(){
        val groups=VoiceprintGroupPool.groups("nolee_wear")
        assertNull(VoiceprintGroupPool.enrollmentGroup("nolee_wear",groups.toSet(),groups.associateWith{20}))
    }
}
