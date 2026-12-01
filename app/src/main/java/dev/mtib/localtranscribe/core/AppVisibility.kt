package dev.mtib.localtranscribe.core

/**
 * Whether the app's own UI is on screen. Analysis and memory work is deliberately limited to that
 * time: in the background the app only records and transcribes, so a day of listening doesn't also
 * spend battery and DeepSeek tokens on analysis the user can't see.
 */
object AppVisibility {
    @Volatile
    var visible: Boolean = false
}
