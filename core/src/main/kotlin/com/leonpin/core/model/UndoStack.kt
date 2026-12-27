package com.leonpin.core.model

class UndoStack<T>(
    initial: T,
    private val maxSize: Int = 40,
) {
    private val stack = ArrayDeque<T>()
    private val redoStack = ArrayDeque<T>()

    init {
        require(maxSize >= 1) { "maxSize must be at least 1" }
        stack.addLast(initial)
    }

    val current: T
        get() = stack.last()

    val canUndo: Boolean
        get() = stack.size > 1

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    fun allStates(): List<T> =
        if (redoStack.isEmpty()) {
            stack.toList()
        } else {
            buildList(stack.size + redoStack.size) {
                addAll(stack)
                addAll(redoStack)
            }
        }

    fun push(state: T) {
        if (state == stack.last()) return
        redoStack.clear()
        stack.addLast(state)
        while (stack.size > maxSize) {
            stack.removeFirst()
        }
    }

    fun undo(): T {
        if (stack.size > 1) {
            redoStack.addLast(stack.removeLast())
        }
        return stack.last()
    }

    fun redo(): T {
        if (redoStack.isNotEmpty()) {
            stack.addLast(redoStack.removeLast())
        }
        return stack.last()
    }

    fun reset(state: T) {
        stack.clear()
        redoStack.clear()
        stack.addLast(state)
    }
}
