package com.swedishfrenchpress.felt.Core.Bitcoin

import org.junit.Assert.assertEquals
import org.junit.Test

/** The Receive tab's whole address, in groups of four. */
class AddressGroupingTest {
    private val address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

    @Test
    fun aNativeSegwitAddressMakesElevenGroupsOnTwoLines() {
        assertEquals(42, address.length)
        val groups = AddressGrouping.groups(address)
        assertEquals(11, groups.size)
        assertEquals(listOf("bc1q", "cr8t", "e4kr"), groups.take(3))
        assertEquals("the last group is what is left over", "yu", groups.last())
        assertEquals(address, groups.joinToString(""))

        val lines = AddressGrouping.lines(address, groupsPerLine = 6)
        assertEquals(listOf(6, 5), lines.map { it.size })
        assertEquals("bc1q cr8t e4kr 609g cawu tmrz", lines[0].joinToString(" "))
        assertEquals("a0j4 xv80 jy8z 306f yu", lines[1].joinToString(" "))
    }

    @Test
    fun aNarrowerWidthTakesFewerGroupsPerLineAndNeverCutsTheAddress() {
        assertEquals(listOf(6, 5, 4, 3, 2), AddressGrouping.GROUPS_PER_LINE)
        for (count in AddressGrouping.GROUPS_PER_LINE) {
            val lines = AddressGrouping.lines(address, count)
            assertEquals(address, lines.flatten().joinToString(""))
            lines.dropLast(1).forEach { assertEquals(count, it.size) }
        }
        assertEquals(listOf(4, 4, 3), AddressGrouping.lines(address, 4).map { it.size })
    }

    @Test
    fun theWidestLineThatFitsIsChosen() {
        // Six groups are 29 characters across: 24 of the address and five spaces.
        assertEquals(29, AddressGrouping.lineLength(6))
        assertEquals(9, AddressGrouping.lineLength(2))
        assertEquals(6, AddressGrouping.groupsPerLine { true })
        assertEquals(4, AddressGrouping.groupsPerLine { it <= 4 })
        assertEquals("two groups even when nothing fits", 2, AddressGrouping.groupsPerLine { false })
    }

    @Test
    fun otherAddressLengthsGroupTheSameWay() {
        // A regtest address is 44 characters: eleven full groups.
        val regtest = "bcrt1q6rz28mcfaxtmd6v789l9rrlrusdprr9pf82e6c"
        assertEquals(11, AddressGrouping.groups(regtest).size)
        assertEquals(4, AddressGrouping.groups(regtest).last().length)
        // A legacy address of 34: eight groups and two characters over.
        assertEquals(9, AddressGrouping.groups("1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2").size)
    }
}
