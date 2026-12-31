// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.accents

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The shipped model, run like in the keyboard. */
class AccentNetTest {
    private val accents = File("src/main/assets/accents_hu.bin").inputStream().use { Accents(AccentNet(it)) }

    private fun plain(text: String) = String(text.map { char ->
        val index = "áéíóöőúüűÁÉÍÓÖŐÚÜŰ".indexOf(char)
        if (index < 0) char else "aeiooouuuAEIOOOUUU"[index]
    }.toCharArray())

    // the same as tools/accent-model/try.py prints with the trained model
    @Test fun sentencesGetTheSameAccentsAsInTraining() {
        listOf(
            "üdv, a hétfői megbeszélés elmarad mert a főnök beteg lett",
            "Szia! Mikor érkezel? Már nagyon várlak, siess kérlek.",
            "nem tudom meg hogy megyek e holnap, majd kiderül",
            "Köszönöm szépen a segítséget, igazán kedves tőled!",
            "el kell mennem a boltba tejért és kenyérért, kérsz valamit?",
            "A gyerekek már alszanak, én meg dolgozom egy kicsit.",
            "Öt perc múlva ott leszek a kapu előtt.",
            "Kívánok nektek boldog új évet és sok sikert!",
            "Megbeszéltük a főnökkel, hogy péntekig elküldöm a jelentést.",
            "hogy vagy? régen láttalak, mi újság veletek",
            "Sajnos későn értem haza, mert dugó volt az autópályán.",
            "Az iPhone 15 és a Samsung Galaxy közül melyik a jobb?",
            "The meeting is at five, see you there.",
        ).forEach { assertEquals(it, accents.restore(plain(it))) }
    }

    // the network only learned about the middle of texts, see Accents.restore
    @Test fun theEdgesOfTheTextAreRightToo() {
        listOf("két", "kutyám", "én is", "köszi", "négy", "több", "Újra itt")
            .forEach { assertEquals(it, accents.restore(plain(it))) }
    }

    @Test fun addressesTagsAndShortCapitalsStay() {
        fun kept(text: String, vararg parts: String) {
            val result = accents.restore(text)
            assertEquals(text.length, result.length)
            assertEquals(text, plain(result))
            parts.forEach { assertEquals(true, it in result, "$it in $result") }
        }
        kept("irj az utos@fonok.hu cimre", "utos@fonok.hu", "írj", "címre")
        kept("nezd meg: https://pelda.hu/fooldal es a www.utazas.hu oldalt", "https://pelda.hu/fooldal", "www.utazas.hu", "nézd")
        kept("sok a teendo #hetfo", "#hetfo", "teendő")
        kept("az EU uj szabalya OK", "EU", "OK", "új")
        kept("kuldd el A4 meretben", "A4", "küldd")
    }

    @Test fun okStaysAtTheEndOfASentence() {
        assertEquals("ok, megyek", accents.restore("ok, megyek"))
        assertEquals("rendben, ok", accents.restore("rendben, ok"))
        assertEquals("Ok. Köszönöm", accents.restore("Ok. Koszonom"))
        assertEquals("ők nem jönnek", accents.restore("ok nem jonnek"))
    }

    @Test fun accentsWhichAreThereStay() {
        assertEquals("Árvíztűrő tükörfúrógép", accents.restore("Árvíztűrő tükörfúrógép"))
        assertEquals("", accents.restore(""))
        assertEquals("123 :) 😀", accents.restore("123 :) 😀"))
    }
}
