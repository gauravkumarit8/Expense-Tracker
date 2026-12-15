package com.autoexpensetracker.util

/** Hides the add button while a list scrolls down, so it does not sit over the amounts. */
object FabScroll {
    /** [consumedY] is what the list scrolled, [availableY] what was left over; negative is downwards. */
    fun visibleAfter(visible: Boolean, consumedY: Float, availableY: Float): Boolean = when {
        consumedY < -1f -> false
        consumedY > 1f || availableY > 1f -> true
        else -> visible
    }
}
