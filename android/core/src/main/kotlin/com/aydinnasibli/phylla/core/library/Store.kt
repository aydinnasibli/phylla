// The small observable stores the data modules keep (the shelf, settings,
// annotations, stats...): the app reads a value and is told to read again
// when the store changes (a ViewModel wraps these in its own state).
package com.aydinnasibli.phylla.core.library

import java.util.concurrent.CopyOnWriteArrayList

open class Store {
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Call `listener` after every change; close the result to stop. */
    fun subscribe(listener: () -> Unit): AutoCloseable {
        listeners.add(listener)
        return AutoCloseable { listeners.remove(listener) }
    }

    /** Tell everything reading from this store to read again. */
    fun notifyChanged() {
        for (l in listeners) l()
    }
}
