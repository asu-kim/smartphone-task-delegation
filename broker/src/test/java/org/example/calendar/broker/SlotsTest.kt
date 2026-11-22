package org.example.calendar.broker
import org.junit.Assert.assertEquals
import org.junit.Test

class SlotsTest {
    @Test fun allPatternsAndAlternateApprovalOrder() {
        val oracle=listOf("10:00","10:00","10:00","10:00","11:00","11:00","14:00","none")
        for(mask in 0..7) {
            val busy=mask.toString(2).padStart(3,'0').map { it=='1' }
            assertEquals(oracle[mask],Slots.first(busy,Slots.ids))
        }
        assertEquals("14:00",Slots.first(listOf(false,true,false),Slots.ids.reversed()))
    }
}
