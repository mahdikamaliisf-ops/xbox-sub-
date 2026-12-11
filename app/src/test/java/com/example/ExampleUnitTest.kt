package com.example

import org.junit.Assert.*
import org.junit.Test

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun testGamingDictionaryTranslation() {
    val translatedQuest = com.example.engine.GamingDictionary.translateOffline("Main Quest")
    assertEquals("مأموریت اصلی", translatedQuest)

    val translatedBoss = com.example.engine.GamingDictionary.translateOffline("boss")
    assertEquals("غول آخر (باس)", translatedBoss)

    val translatedDialogue = com.example.engine.GamingDictionary.translateOffline("Where are we going?")
    assertEquals("کجا داریم میریم؟", translatedDialogue)
  }
}
