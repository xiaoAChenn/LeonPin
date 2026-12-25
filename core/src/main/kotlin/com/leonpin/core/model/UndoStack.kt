package com.leonpin.core.model

class UndoStack<T>(
    initial: T,
    private val maxSize: Int = 40,
) {
    private val stack = ArrayDeque<T>()

    init {
        require(maxSize >= 1) { "maxSize must be at least 1" }
        stack.addLast(initial)
    }

    val current: T
        get() = stack.last()

    val canUndo: Boolean
        get() = stack.size > 1

    fun push(state: T) {
        if (state == stack.last()) return
        stack.addLast(state)
        while (stack.size > maxSize) {
            stack.removeFirst()
        }
    }

    fun undo(): T {
        if (stack.size > 1) {
            stack.removeLast()
        }
        return stack.last()
    }

    fun reset(state: T) {
        stack.clear()
        stack.addLast(state)
    }
}
