package app.oriel.playback

import android.net.Uri
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.oriel.TestApp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class, sdk = [35])
class AudioEnhancerTest {
    @Test fun boostGainIsZeroWhenDisabled() {
        assertEquals(0, AudioEnhancer.computeBoostGainMb(volumeBoostDb = 0, loudnessDb = -8.0, stableVolume = false))
        assertEquals(0, AudioEnhancer.computeBoostGainMb(volumeBoostDb = 0, loudnessDb = 3.0, stableVolume = true))
    }

    @Test fun boostGainNormalizesQuietVideosAndCapsSafely() {
        assertEquals(300, AudioEnhancer.computeBoostGainMb(volumeBoostDb = 3, loudnessDb = null, stableVolume = false))
        assertEquals(600, AudioEnhancer.computeBoostGainMb(volumeBoostDb = 0, loudnessDb = -10.0, stableVolume = true))
        assertEquals(450, AudioEnhancer.computeBoostGainMb(volumeBoostDb = 0, loudnessDb = -4.5, stableVolume = true))
        assertEquals(1500, AudioEnhancer.computeBoostGainMb(volumeBoostDb = 12, loudnessDb = -8.0, stableVolume = true))
        assertEquals(600, AudioEnhancer.computeBoostGainMb(volumeBoostDb = 6, loudnessDb = Double.NaN, stableVolume = true))
        assertEquals(600, AudioEnhancer.computeBoostGainMb(volumeBoostDb = 6, loudnessDb = Double.NEGATIVE_INFINITY, stableVolume = true))
    }

    @Test fun preferOpusRanksOpusAheadOfAacInHls() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="233",NAME="English",DEFAULT=YES,AUTOSELECT=YES,URI="https://example.org/he.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="234",NAME="English",DEFAULT=YES,AUTOSELECT=YES,URI="https://example.org/lc.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="251",NAME="English",DEFAULT=YES,AUTOSELECT=YES,URI="https://example.org/opus.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=300000,CODECS="avc1.4D4015,mp4a.40.5",RESOLUTION=426x240,AUDIO="233"
            https://example.org/v240.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1000000,CODECS="vp09.00.40.08,mp4a.40.2",RESOLUTION=1280x720,AUDIO="234"
            https://example.org/v720.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1500000,CODECS="vp09.00.40.08,opus",RESOLUTION=1920x1080,AUDIO="251"
            https://example.org/v1080.m3u8
        """.trimIndent()
        val parsed = AudioRenditionOrder(preferLow = { false }, preferOpus = { true })
            .createPlaylistParser()
            .parse(Uri.parse("https://example.org/master.m3u8"), master.byteInputStream()) as HlsMultivariantPlaylist
        assertEquals(listOf("251", "234", "233"), parsed.audios.map { it.groupId })
    }
}
