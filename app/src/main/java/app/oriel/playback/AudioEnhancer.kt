package app.oriel.playback

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.oriel.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Per-player audio leveling and optional gain boost using Android's built-in DSP:
 * - On Android 9+, [DynamicsProcessing] provides gentle broadband leveling and a -1 dB limiter.
 * - [LoudnessEnhancer] applies explicit user boost and quiet-video normalization when enabled.
 *
 * Effects are created only while enabled, wrapped defensively so devices whose audio HAL rejects
 * an effect keep playing without crashing, and released whenever disabled or closed.
 */
@OptIn(UnstableApi::class)
class AudioEnhancer {
    private var sessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var stableVolume: Boolean = false
    private var boostDb: Int = 0
    private var loudnessDb: Double? = null
    private var dynamics: DynamicsProcessing? = null
    private var loudness: LoudnessEnhancer? = null
    private var detached: (() -> Unit)? = null

    fun attach(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == C.AUDIO_SESSION_ID_UNSET) return
        if (sessionId == audioSessionId) return
        releaseEffects()
        sessionId = audioSessionId
        apply()
    }

    fun update(stableVolume: Boolean, boostDb: Int, loudnessDb: Double? = this.loudnessDb) {
        if (this.stableVolume == stableVolume && this.boostDb == boostDb && this.loudnessDb == loudnessDb) return
        this.stableVolume = stableVolume
        this.boostDb = boostDb
        this.loudnessDb = loudnessDb
        apply()
    }

    fun setLoudnessDb(loudnessDb: Double?) {
        if (this.loudnessDb == loudnessDb) return
        this.loudnessDb = loudnessDb
        if (stableVolume || boostDb > 0) apply()
    }

    fun close() {
        detached?.invoke()
        detached = null
        releaseEffects()
        sessionId = C.AUDIO_SESSION_ID_UNSET
    }

    private fun apply() {
        if (sessionId <= 0 || sessionId == C.AUDIO_SESSION_ID_UNSET) return
        val needDynamics = stableVolume && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        if (needDynamics) ensureDynamics() else releaseDynamics()

        val gainMb = computeBoostGainMb(boostDb, loudnessDb, stableVolume)
        if (gainMb > 0) applyLoudness(gainMb) else releaseLoudness()
    }

    private fun ensureDynamics() {
        if (dynamics != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        dynamics = runCatching { createDynamics(sessionId) }.getOrNull()
    }

    private fun applyLoudness(gainMb: Int) {
        val effect = loudness ?: runCatching { LoudnessEnhancer(sessionId) }.getOrNull()?.also { loudness = it } ?: return
        runCatching {
            effect.setTargetGain(gainMb)
            effect.enabled = true
        }.onFailure {
            releaseLoudness()
        }
    }

    private fun releaseEffects() {
        releaseDynamics()
        releaseLoudness()
    }

    private fun releaseDynamics() {
        runCatching { dynamics?.release() }
        dynamics = null
    }

    private fun releaseLoudness() {
        runCatching { loudness?.release() }
        loudness = null
    }

    companion object {
        const val MAX_BOOST_DB = 12
        const val MAX_GAIN_MB = 1500
        private const val MAX_NORM_DB = 6.0

        /** Computes non-negative LoudnessEnhancer gain in millibels from boost and YouTube loudness metadata. */
        internal fun computeBoostGainMb(volumeBoostDb: Int, loudnessDb: Double?, stableVolume: Boolean): Int {
            val boostMb = volumeBoostDb.coerceIn(0, MAX_BOOST_DB) * 100
            val normMb = if (stableVolume && loudnessDb != null && loudnessDb.isFinite() && loudnessDb < 0.0) {
                ((-loudnessDb).coerceAtMost(MAX_NORM_DB) * 100.0).roundToInt()
            } else {
                0
            }
            return (boostMb + normMb).coerceIn(0, MAX_GAIN_MB)
        }

        @RequiresApi(Build.VERSION_CODES.P)
        private fun createDynamics(sessionId: Int): DynamicsProcessing {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                /* channelCount = */ 2,
                /* preEqInUse = */ false,
                /* preEqBandCount = */ 0,
                /* mbcInUse = */ true,
                /* mbcBandCount = */ 1,
                /* postEqInUse = */ false,
                /* postEqBandCount = */ 0,
                /* limiterInUse = */ true,
            ).setPreferredFrameDuration(10f).apply {
                val mbc = DynamicsProcessing.Mbc(true, true, 1)
                val band = mbc.getBand(0).apply {
                    isEnabled = true
                    cutoffFrequency = 20_000f
                    attackTime = 10f
                    releaseTime = 180f
                    ratio = 3.0f
                    threshold = -24f
                    kneeWidth = 6f
                    noiseGateThreshold = -60f
                    expanderRatio = 1.0f
                    preGain = 0f
                    postGain = 3.5f
                }
                mbc.setBand(0, band)
                val limiter = DynamicsProcessing.Limiter(true, true, 0, 2f, 80f, 10.0f, -1.0f, 0f)
                setMbcAllChannelsTo(mbc)
                setLimiterAllChannelsTo(limiter)
            }.build()
            return DynamicsProcessing(0, sessionId, config).apply { enabled = true }
        }

        /** Binds a new [AudioEnhancer] to [player]'s audio session, current video loudness, and settings flow. */
        fun bind(player: ExoPlayer, graph: AppGraph, scope: CoroutineScope): AudioEnhancer {
            val enhancer = AudioEnhancer()
            val refreshLoudness = {
                val id = player.currentMediaItem?.mediaId
                enhancer.setLoudnessDb(id?.let(graph.resolver::loudnessFor))
            }
            val listener = object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) = enhancer.attach(audioSessionId)
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refreshLoudness()
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) refreshLoudness()
                }
            }
            player.addListener(listener)
            enhancer.attach(player.audioSessionId)
            val job = scope.launch {
                graph.settings.state
                    .map { it.stableVolume to it.volumeBoost.db }
                    .distinctUntilChanged()
                    .collect { (stable, boostDb) ->
                        val id = player.currentMediaItem?.mediaId
                        enhancer.update(stable, boostDb, id?.let(graph.resolver::loudnessFor))
                    }
            }
            enhancer.detached = {
                job.cancel()
                player.removeListener(listener)
            }
            return enhancer
        }
    }
}
