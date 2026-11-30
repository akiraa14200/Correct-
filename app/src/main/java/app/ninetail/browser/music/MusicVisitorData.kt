/*
 * 9tail shared YouTube Music visitor context.
 * Playback resolver adapted from Velune (GPL-3.0).
 */
package app.ninetail.browser.music

object MusicVisitorData {
    @Volatile
    @JvmStatic
    var value: String? = null
}
