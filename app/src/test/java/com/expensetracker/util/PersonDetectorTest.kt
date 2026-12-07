package com.autoexpensetracker.util

import com.autoexpensetracker.Checks
import org.junit.Test

class PersonDetectorTest {
    private val checks = Checks()
    private fun check(n: String, ok: Boolean) = checks.check(n, ok)

    @Test
    fun recognisesPeopleAndNotBusinesses() {
        fun p(s: String?) = PersonDetector.looksLikePerson(s)
        check("first and last name", p("Ravi Kumar"))
        check("capitals", p("RAVI KUMAR"))
        check("three words", p("Ramesh Chandra Gupta"))
        check("initial and surname", p("R. Sharma"))
        check("female name", p("Priya Singh"))
        check("muslim name", p("Mohd Salim"))
        check("phone number UPI ID", p("9876543210@ybl"))
        check("phone number UPI ID other handle", p("8123456789@okicici"))
        check("apostrophe", p("Ravi D'Souza Kumar"))
        check("null", !p(null))
        check("blank", !p("  "))
        check("one word", !p("Ravi"))
        check("four words", !p("Ravi Kumar Singh Yadav"))
        check("business word", !p("Sharma Traders"))
        check("store", !p("Gupta General Store"))
        check("pvt ltd", !p("Rahul Enterprises Pvt Ltd"))
        check("tea stall", !p("Sharma Tea Stall"))
        check("unknown brand", !p("Blue Tokai"))
        check("digits in name", !p("Ravi Kumar 2"))
        check("normal UPI ID", !p("swiggy@icici"))
        check("phone-like but starts with 1", !p("1234567890@ybl"))
        check("too long", !p("Ravi Kumar ".repeat(5)))
        check("symbols", !p("Ravi-Kumar"))
        check("only common words but no name", !p("Green Valley"))
        checks.assertAll()
    }
}
