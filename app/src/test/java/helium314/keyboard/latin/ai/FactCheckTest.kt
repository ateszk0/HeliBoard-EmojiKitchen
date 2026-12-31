// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The warning about numbers and days the model changed. */
class FactCheckTest {
    @Test fun faithfulRewritesAndTranslationsPass() {
        assertFalse(FactCheck.differs("csutortokon 3 orakor", "Csütörtökön 3 órakor."))
        assertFalse(FactCheck.differs("The meeting is on Thursday at 3 pm.", "A találkozó csütörtökön 15 órakor lesz."))
        assertFalse(FactCheck.differs("Kedden 15:00-kor, a 12-es teremben", "On Tuesday at 3:00 pm, in room 12"))
        assertFalse(FactCheck.differs("Your appointment is on 12 March at 08:45.", "Március 12-én 8:45-kor várjuk."))
        assertFalse(FactCheck.differs("Vasárnap és hétfőn zárva", "Closed on Sunday and Monday"))
        // words which only look like a day
        assertFalse(FactCheck.differs("Kedves Anna, szerintem jó", "Dear Anna, I think it is good"))
        assertFalse(FactCheck.differs("", ""))
    }

    @Test fun aChangedDayIsFound() {
        assertTrue(FactCheck.differs("moved to Thursday", "áttéve hétfőre"))
        assertTrue(FactCheck.differs("pénteken jövök", "I'll come on Saturday"))
        assertTrue(FactCheck.differs("jövök majd", "jövök majd kedden"))
    }

    @Test fun aLostOrChangedNumberIsFound() {
        assertTrue(FactCheck.differs("2500 forint", "250 forint"))
        assertTrue(FactCheck.differs("a 7-es busz", "a busz"))
        assertTrue(FactCheck.differs("3 alma és 3 körte", "3 alma és körte"))
        assertTrue(FactCheck.differs("20 perc", "32 perc"))
    }
}
