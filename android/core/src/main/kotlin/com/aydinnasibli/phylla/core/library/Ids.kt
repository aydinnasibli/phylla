// Ids for things the app makes (books, highlights, collections, waiting
// marks): the time, so they sort by when they were made, and a few random
// characters, so two made in the same millisecond differ.
package com.aydinnasibli.phylla.core.library

import kotlin.random.Random

fun newId(): String {
    val sb = StringBuilder(System.currentTimeMillis().toString(36))
    repeat(6) { sb.append("0123456789abcdefghijklmnopqrstuvwxyz"[Random.nextInt(36)]) }
    return sb.toString()
}
