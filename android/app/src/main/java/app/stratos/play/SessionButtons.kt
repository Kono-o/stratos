package app.stratos.play

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand

/** What the extra buttons on the car screen, lock screen and notification need to know. */
internal data class Playing(
    val episode: Boolean = false, val liked: Boolean = false, val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF, val radio: Boolean = false, val speed: Float = 1f,
)

internal val SPEEDS = listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
internal fun nextSpeed(now: Float) = SPEEDS[(SPEEDS.indexOf(now) + 1) % SPEEDS.size]

/** Buttons beside play, previous and next. The first two also fit on the phone's lock screen. */
@OptIn(UnstableApi::class)
internal object SessionButtons {
    val LIKE = SessionCommand("app.stratos.LIKE", Bundle.EMPTY)
    val SHUFFLE = SessionCommand("app.stratos.SHUFFLE", Bundle.EMPTY)
    val REPEAT = SessionCommand("app.stratos.REPEAT", Bundle.EMPTY)
    val RADIO = SessionCommand("app.stratos.RADIO", Bundle.EMPTY)
    val SPEED = SessionCommand("app.stratos.SPEED", Bundle.EMPTY)
    val all = listOf(LIKE, SHUFFLE, REPEAT, RADIO, SPEED)

    private fun button(icon: Int, name: String, command: SessionCommand) =
        CommandButton.Builder(icon).setDisplayName(name).setSessionCommand(command).setSlots(CommandButton.SLOT_OVERFLOW).build()

    fun of(now: Playing): List<CommandButton> = if (now.episode) listOf(
        // A podcast is one long track, so these take the places of previous and next.
        CommandButton.Builder(CommandButton.ICON_SKIP_BACK_15).setDisplayName("Back 15 seconds")
            .setPlayerCommand(Player.COMMAND_SEEK_BACK).setSlots(CommandButton.SLOT_BACK).build(),
        CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_30).setDisplayName("Forward 30 seconds")
            .setPlayerCommand(Player.COMMAND_SEEK_FORWARD).setSlots(CommandButton.SLOT_FORWARD).build(),
        button(when (now.speed) {
            1f -> CommandButton.ICON_PLAYBACK_SPEED_1_0
            1.5f -> CommandButton.ICON_PLAYBACK_SPEED_1_5
            2f -> CommandButton.ICON_PLAYBACK_SPEED_2_0
            else -> CommandButton.ICON_PLAYBACK_SPEED
        }, "Speed ${now.speed.toString().removeSuffix(".0")}×", SPEED),
    ) else listOfNotNull(
        button(if (now.liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED, if (now.liked) "Remove from Liked songs" else "Like", LIKE),
        button(if (now.shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF, if (now.shuffle) "Shuffle is on" else "Shuffle", SHUFFLE),
        button(when (now.repeat) {
            Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
            Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
            else -> CommandButton.ICON_REPEAT_OFF
        }, when (now.repeat) {
            Player.REPEAT_MODE_ONE -> "Repeating this song"
            Player.REPEAT_MODE_ALL -> "Repeating the queue"
            else -> "Repeat"
        }, REPEAT),
        if (now.radio) button(CommandButton.ICON_RADIO, "More like this", RADIO) else null,
    )

    /**
     * Android Auto shows rewind and fast forward in place of previous and next when it's offered both,
     * so songs only offer the pair that makes sense for them.
     */
    fun commands(episode: Boolean): Player.Commands = androidx.media3.session.MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
        .removeIf(Player.COMMAND_SEEK_BACK, !episode).removeIf(Player.COMMAND_SEEK_FORWARD, !episode).build()
}
