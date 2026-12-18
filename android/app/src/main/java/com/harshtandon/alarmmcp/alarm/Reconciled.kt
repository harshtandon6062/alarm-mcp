package com.harshtandon.alarmmcp.alarm

/**
 * The phone's answer to the Worker's question about a request whose deadline passed with no answer
 * (#19). [firstTime] is true only when the phone has just recorded that it never had the request.
 */
internal data class Reconciled<out T>(val answer: T, val firstTime: Boolean)
