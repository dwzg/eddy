package app.eddy.protocol

import kotlinx.coroutines.test.TestScope

/** A simulated derailleur with a link and writer, after the handshake. */
internal data class Connected(val fake: FakeEds, val link: EdsLink, val writer: EdsWriter)

internal suspend fun TestScope.connected(startGear: Int = 5): Connected {
    val fake = FakeEds(backgroundScope, startGear = startGear)
    val link = EdsLink(fake)
    EdsReader(link).handshake()
    return Connected(fake, link, EdsWriter(link))
}

/** Frames of [cmd] the simulated derailleur received. */
internal fun FakeEds.sent(cmd: Int): List<Frame> = received.filter { it.cmd == cmd }
