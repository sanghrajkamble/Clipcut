package com.vynora.editor

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.*
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.effect.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.*
import androidx.media3.ui.PlayerView
import com.google.common.collect.ImmutableList
import java.io.File

data class Clip(val uri: Uri, var start: Long, var end: Long, var speed: Float = 1f,
    var volume: Float = 1f, var crop: Int = 0, var transition: Int = 0,
    var motion: Int = 0, var chroma: Int = 0)

class MainActivity : Activity() {
    private val clips = mutableListOf<Clip>()
    private var selected = 0
    private var music: Uri? = null
    private var caption = ""
    private var filter = 0
    private val filters = arrayOf("None", "B&W", "Bright", "Contrast", "Invert",
        "Sepia", "Saturate", "Blur", "Warm", "Cool")
    private var sticker = ""
    private var photo: Uri? = null
    private var textAnim = 0
    private var voice: File? = null
    private var recorder: MediaRecorder? = null
    private lateinit var player: ExoPlayer
    private lateinit var timeline: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        player = ExoPlayer.Builder(this).build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                clips.getOrNull(player.currentMediaItemIndex)?.let { player.setPlaybackSpeed(it.speed) }
            }
        })
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        val view = PlayerView(this).also { it.player = player }
        root.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
        status = TextView(this).apply { text = "Clipcut: Add Video दाबा"; setPadding(24, 12, 24, 12) }
        root.addView(status)
        timeline = LinearLayout(this)
        root.addView(HorizontalScrollView(this).apply { addView(timeline) })
        val tools = LinearLayout(this)
        fun tool(name: String, action: () -> Unit) =
            tools.addView(Button(this).apply { text = name; setOnClickListener { action() } })
        tool("Add Video") { pick("video/*", 1) }
        tool("Split") { split() }
        tool("Trim Start") { edit { c, p -> c.start = p } }
        tool("Trim End") { edit { c, p -> c.end = p } }
        tool("Delete") { if (selected in clips.indices) { clips.removeAt(selected); refresh() } }
        tool("Move Left") {
            if (selected > 0 && selected < clips.size) {
                clips.add(selected - 1, clips.removeAt(selected)); selected--; refresh()
            }
        }
        tool("Speed") {
            val v = floatArrayOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f)
            choose("Speed", v.map { "${it}x" }.toTypedArray()) { i ->
                clips.getOrNull(selected)?.speed = v[i]; refresh()
            }
        }
        tool("Filter") { choose("Filter", filters) { filter = it; info() } }
        tool("Text") {
            val input = EditText(this).apply { setText(caption) }
            AlertDialog.Builder(this).setTitle("Text").setView(input)
                .setPositiveButton("OK") { _, _ -> caption = input.text.toString(); info() }.show()
        }
        tool("Crop") { option("Crop", arrayOf("None", "Zoom 80%", "Zoom 60%", "Fill 9:16")) { c, i -> c.crop = i } }
        tool("Transition") { option("Transition", arrayOf("None", "Fade", "Zoom In")) { c, i -> c.transition = i } }
        tool("Volume") {
            val v = floatArrayOf(0f, 0.5f, 1f, 1.5f)
            option("Volume", arrayOf("Mute", "50%", "100%", "150%")) { c, i -> c.volume = v[i] }
        }
        tool("Sticker") {
            val e = arrayOf("None", "😀", "😍", "🔥", "❤️", "⭐", "🎉")
            choose("Sticker", e) { sticker = if (it == 0) "" else e[it]; info() }
        }
        tool("Voice Rec/Stop") { toggleVoice() }
        tool("Keyframe") { option("Motion", arrayOf("None", "Zoom In", "Zoom Out", "Pan")) { c, i -> c.motion = i } }
        tool("Green Screen") { option("Background", arrayOf("Off", "Black", "White", "Blue")) { c, i -> c.chroma = i } }
        tool("Text Anim") { choose("Animation", arrayOf("None", "Fade", "Slide Up", "Pop")) { textAnim = it } }
        tool("Photo Layer") { pick("image/*", 4) }
        tool("Music") { pick("audio/*", 2) }
        tool("Export") {
            val w = intArrayOf(720, 1080, 2160)
            choose("Quality", arrayOf("720p", "1080p", "4K")) { export(w[it], w[it] * 16 / 9) }
        }
        root.addView(HorizontalScrollView(this).apply { addView(tools) })
        setContentView(root)
    }

    private fun choose(title: String, items: Array<String>, done: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(items) { _, i -> done(i) }.show()
    }

    private fun option(title: String, items: Array<String>, set: (Clip, Int) -> Unit) {
        choose(title, items) { i -> clips.getOrNull(selected)?.let { set(it, i) }; info() }
    }

    private fun toggleVoice() {
        if (recorder != null) { stopVoice(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 3)
            return
        }
        val f = File(cacheDir, "voice_${System.currentTimeMillis()}.m4a")
        try {
            @Suppress("DEPRECATION")
            recorder = MediaRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOutputFile(f.absolutePath)
                prepare()
                start()
            }
            voice = f
            player.volume = 0f
            player.seekTo(0, 0)
            player.play()
            status.text = "Recording... थांबवण्यासाठी पुन्हा Voice दाबा"
        } catch (e: Exception) {
            recorder?.release(); recorder = null
            status.text = "Recording सुरू झाले नाही"
        }
    }

    private fun stopVoice() {
        val r = recorder ?: return
        try { r.stop() } catch (e: RuntimeException) { voice = null }
        r.release(); recorder = null
        player.pause(); player.volume = 1f
        info()
    }

    private fun pick(type: String, code: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type)
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, code == 1)
        startActivityForResult(i, code)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (result != RESULT_OK || data == null) return
        val clipData = data.clipData
        val uris = if (clipData != null) (0 until clipData.itemCount).map { clipData.getItemAt(it).uri }
                   else listOfNotNull(data.data)
        if (code == 4) { photo = uris.firstOrNull(); return }
        if (code == 2) { music = uris.firstOrNull(); info(); return }
        for (u in uris) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(this, u)
                val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
                if (d > 0) clips.add(Clip(u, 0, d))
            } catch (e: Exception) {
                status.text = "ही file उघडता आली नाही"
            } finally { r.release() }
        }
        refresh()
    }

    private fun item(c: Clip) = MediaItem.Builder().setUri(c.uri).setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.start).setEndPositionMs(c.end).build()
    ).build()

    private fun refresh() {
        selected = selected.coerceIn(0, maxOf(0, clips.size - 1))
        timeline.removeAllViews()
        clips.forEachIndexed { i, c ->
            timeline.addView(Button(this).apply {
                text = "${i + 1} • ${(c.end - c.start) / 1000f}s • ${c.speed}x"
                if (i == selected) setTextColor(Color.CYAN)
                setOnClickListener { selected = i; refresh() }
            })
        }
        player.setMediaItems(clips.map { item(it) })
        player.prepare()
        if (clips.isNotEmpty()) {
            player.seekTo(selected, 0)
            player.setPlaybackSpeed(clips[selected].speed)
        }
        info()
    }

    private fun info() {
        status.text = "Clips: ${clips.size} | Filter: ${filters[filter]} | Text: ${caption.ifEmpty { "-" }} | Music: ${if (music == null) "-" else "✓"} | Voice: ${if (voice == null) "-" else "✓"} | $sticker"
    }

    // playhead च्या जागी निवडलेली clip बदलतो
    private fun edit(change: (Clip, Long) -> Unit) {
        val i = player.currentMediaItemIndex
        val c = clips.getOrNull(i) ?: return
        val p = c.start + player.currentPosition
        if (p <= c.start + 100 || p >= c.end - 100) return
        selected = i
        change(c, p)
        refresh()
    }

    private fun split() = edit { c, p ->
        clips.add(selected + 1, c.copy(start = p))
        c.end = p
    }

    private fun export(w: Int, h: Int) {
        if (clips.isEmpty()) return
        stopVoice()
        player.pause()
        val videos = clips.map { c ->
            val audio = mutableListOf<AudioProcessor>()
            val video = mutableListOf<Effect>()
            if (c.volume != 1f) {
                val mixer = ChannelMixingAudioProcessor()
                for (n in 1..2) mixer.putChannelMixingMatrix(ChannelMixingMatrix.create(n, n).scaleBy(c.volume))
                audio.add(mixer)
            }
            if (c.speed != 1f) {
                audio.add(SonicAudioProcessor().apply { setSpeed(c.speed) })
                video.add(SpeedChangeEffect(c.speed))
            }
            val bg = arrayOf(floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 1f, 1f), floatArrayOf(0f, 0f, 1f))
            if (c.chroma > 0) video.add(ChromaKey(bg[c.chroma - 1]))
            if (c.crop == 1) video.add(Crop(-0.8f, 0.8f, -0.8f, 0.8f))
            if (c.crop == 2) video.add(Crop(-0.6f, 0.6f, -0.6f, 0.6f))
            when (filter) {
                5 -> video.add(RgbMatrix { _, _ -> floatArrayOf(
                    0.393f, 0.349f, 0.272f, 0f, 0.769f, 0.686f, 0.534f, 0f,
                    0.189f, 0.168f, 0.131f, 0f, 0f, 0f, 0f, 1f) })
                6 -> video.add(HslAdjustment.Builder().adjustSaturation(50f).build())
                7 -> video.add(GaussianBlur(6f))
                8 -> video.add(RgbAdjustment.Builder().setRedScale(1.2f).setBlueScale(0.85f).build())
                9 -> video.add(RgbAdjustment.Builder().setRedScale(0.85f).setBlueScale(1.2f).build())
                1 -> video.add(RgbFilter.createGrayscaleFilter())
                2 -> video.add(Brightness(0.15f))
                3 -> video.add(Contrast(0.3f))
                4 -> video.add(RgbFilter.createInvertedFilter())
            }
            video.add(Presentation.createForWidthAndHeight(w, h,
                if (c.crop == 3) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT))
            val length = ((c.end - c.start) * 1000 / c.speed).toLong()
            var first = -1L
            fun elapsed(t: Long): Long { if (first < 0) first = t; return t - first }
            if (c.transition == 1) video.add(RgbMatrix { t, _ ->
                val e = elapsed(t)
                val f = (minOf(e, length - e) / 400_000f).coerceIn(0f, 1f)
                floatArrayOf(f, 0f, 0f, 0f, 0f, f, 0f, 0f, 0f, 0f, f, 0f, 0f, 0f, 0f, 1f)
            })
            if (c.transition == 2) video.add(MatrixTransformation { t ->
                val z = 1.3f - 0.3f * (elapsed(t) / 500_000f).coerceIn(0f, 1f)
                android.graphics.Matrix().apply { setScale(z, z) }
            })
            if (c.motion > 0) video.add(MatrixTransformation { t ->
                val k = (elapsed(t).toFloat() / length).coerceIn(0f, 1f)
                android.graphics.Matrix().apply {
                    when (c.motion) {
                        1 -> setScale(1f + 0.3f * k, 1f + 0.3f * k)
                        2 -> setScale(1.3f - 0.3f * k, 1.3f - 0.3f * k)
                        else -> { setScale(1.2f, 1.2f); postTranslate(0.2f - 0.4f * k, 0f) }
                    }
                }
            })
            val overlays = mutableListOf<TextureOverlay>()
            fun overlay(text: String, size: Int, x: Float, y: Float) {
                val t = SpannableString(text)
                t.setSpan(AbsoluteSizeSpan(size), 0, t.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
                t.setSpan(ForegroundColorSpan(Color.WHITE), 0, t.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
                val place = OverlaySettings.Builder().setBackgroundFrameAnchor(x, y).build()
                overlays.add(TextOverlay.createStaticTextOverlay(t, place))
            }
            if (caption.isNotEmpty()) {
                val t = SpannableString(caption)
                t.setSpan(AbsoluteSizeSpan(w / 14), 0, t.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
                t.setSpan(ForegroundColorSpan(Color.WHITE), 0, t.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
                overlays.add(object : TextOverlay() {
                    override fun getText(presentationTimeUs: Long) = t
                    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                        val k = (elapsed(presentationTimeUs) / 600_000f).coerceIn(0f, 1f)
                        val y = if (textAnim == 2) -1f + 0.3f * k else -0.7f
                        val size = if (textAnim == 3) 0.3f + 0.7f * k else 1f
                        return OverlaySettings.Builder().setBackgroundFrameAnchor(0f, y)
                            .setScale(size, size).setAlphaScale(if (textAnim == 1) k else 1f).build()
                    }
                })
            }
            photo?.let { uri ->
                val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                    val width = w / 3
                    d.setTargetSize(width, maxOf(1, width * info.size.height / info.size.width))
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                val place = OverlaySettings.Builder().setBackgroundFrameAnchor(-0.6f, 0.7f).build()
                overlays.add(BitmapOverlay.createStaticBitmapOverlay(bitmap, place))
            }
            if (sticker.isNotEmpty()) overlay(sticker, w / 6, 0.6f, 0.7f)
            if (overlays.isNotEmpty()) video.add(OverlayEffect(ImmutableList.copyOf(overlays)))
            EditedMediaItem.Builder(item(c)).setEffects(Effects(audio, video)).build()
        }
        val tracks = mutableListOf(EditedMediaItemSequence(videos))
        music?.let {
            val m = EditedMediaItem.Builder(MediaItem.fromUri(it)).setRemoveVideo(true).build()
            tracks.add(EditedMediaItemSequence(listOf(m), true))
        }
        voice?.let {
            val total = clips.sumOf { c -> ((c.end - c.start) / c.speed).toLong() }
            val v = MediaItem.Builder().setUri(Uri.fromFile(it)).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setEndPositionMs(total).build()).build()
            tracks.add(EditedMediaItemSequence(listOf(EditedMediaItem.Builder(v).build())))
        }
        val composition = Composition.Builder(tracks).experimentalSetForceAudioTrack(true).build()
        val out = File(cacheDir, "clipcut_${System.currentTimeMillis()}.mp4")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val wait = AlertDialog.Builder(this).setMessage("Export होत आहे... App बंद करू नका")
            .setCancelable(false).show()
        Transformer.Builder(this).setVideoMimeType(MimeTypes.VIDEO_H264)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, result: ExportResult) {
                    wait.dismiss(); save(out)
                }
                override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                    wait.dismiss(); out.delete(); status.text = "Export error: ${e.errorCodeName}"
                }
            }).build().start(composition, out.absolutePath)
    }

    private fun save(file: File) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Clipcut")
        }
        try {
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
            contentResolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
            file.delete()
            status.text = "Gallery → Movies/Clipcut मध्ये save झाला"
        } catch (e: Exception) {
            status.text = "Save error: ${e.message}"
        }
    }

    override fun onStop() { super.onStop(); stopVoice(); player.pause() }
    override fun onDestroy() { player.release(); super.onDestroy() }
}
