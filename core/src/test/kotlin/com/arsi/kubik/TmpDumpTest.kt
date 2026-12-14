package com.arsi.kubik

import com.arsi.kubik.level.OriginalGen
import kotlin.test.Test

class TmpDumpTest {
    @Test
    fun dump() {
        for (i in 0 until 4) {
            val o = OriginalGen.objects(i)
            println("уровень $i: ${o.size} объектов")
            println("  " + o.groupingBy { it.type }.eachCount().toSortedMap())
            println("  первые: " + o.take(5).joinToString { "${it.type}@${it.beat}" })
        }
    }
}
