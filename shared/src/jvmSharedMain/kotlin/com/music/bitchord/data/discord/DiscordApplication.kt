package com.music.bitchord.data.discord

/**
 * Griffin's own Discord application (KO: it was BitChord's), shared by the phone
 * and desktop presence.
 *
 * Discord reads more off this id than the code suggests. The local socket on
 * the desktop titles the activity with the application's registered name, some
 * Discord surfaces do the same for a gateway activity that carries it, and an
 * activity with no `large_image` shows the application's icon. Both come from
 * the developer portal entry, so the name there has to stay "Griffin" and its
 * icon is Griffin's mark (tools/griffin_icon.py).
 *
 * It replaced Metrolist's id, inherited along with the Kizzy port, which made
 * presences read "Listening to Metrolist" wherever Discord preferred the
 * application's name to the activity's. BitChord's own id, 1543679166967193620,
 * was used here until ko.104.
 */
object DiscordApplication {
    const val ID = "1577261518246903889"
}
