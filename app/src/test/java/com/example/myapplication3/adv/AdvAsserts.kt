package com.example.myapplication3.adv

import org.junit.Assert

/** Non-null assertion that returns the value (JUnit4's assertNotNull returns Unit). */
fun <T> nn(v: T?, msg: String = "expected a value, got null"): T {
    if (v == null) Assert.fail(msg)
    return v!!
}

fun ints(vararg v: Int): List<Int> = v.toList()
fun ByteArray.u(): List<Int> = map { it.toInt() and 0xFF }

/** Asserts that [block] fails with an AssertionError: used to prove a check can fail. */
fun mustFail(what: String, block: () -> Unit) {
    try {
        block()
    } catch (e: AssertionError) {
        return
    }
    Assert.fail("mutation not caught: $what")
}
