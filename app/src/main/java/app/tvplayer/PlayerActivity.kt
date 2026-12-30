package app.tvplayer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

class PlayerActivity : ComponentActivity() {
    private var player: ExoPlayer? = null
    private var position = 0L

    override fun onStart() {
        super.onStart()
        val uri = intent.data ?: return finish()
        val view = PlayerView(this).apply { keepScreenOn = true }
        setContentView(view)
        player = ExoPlayer.Builder(this).build().also {
            view.player = it
            it.setMediaItem(MediaItem.fromUri(uri), position)
            it.prepare()
            it.play()
        }
        view.requestFocus()
    }

    override fun onStop() {
        position = player?.currentPosition ?: 0L
        player?.release()
        player = null
        super.onStop()
    }
}
