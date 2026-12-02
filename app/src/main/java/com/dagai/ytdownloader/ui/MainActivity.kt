package com.dagai.ytdownloader.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.dagai.ytdownloader.R
import com.dagai.ytdownloader.databinding.ActivityMainBinding
import com.dagai.ytdownloader.model.AudioQuality
import com.dagai.ytdownloader.model.DownloadItem
import com.dagai.ytdownloader.model.MediaFormat
import com.dagai.ytdownloader.model.VideoQuality
import com.dagai.ytdownloader.model.YouTubeUrlParser
import com.dagai.ytdownloader.service.DownloadForegroundService
import com.dagai.ytdownloader.service.DownloadStateStore
import com.google.android.material.chip.Chip
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: DownloadAdapter

    private var selectedFormat = MediaFormat.MP4
    private var selectedVideoQuality = VideoQuality.BEST
    private var selectedAudioQuality = AudioQuality.BEST

    private var pendingDownloadUrl: String? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        pendingDownloadUrl?.let { url ->
            pendingDownloadUrl = null
            enqueueDownload(url)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySafeInsets()
        hideStatusBar()
        setupFormatToggle()
        setupQualityChips()
        setupRecyclerView()
        setupActions()
        observeState()

        handleIncomingIntent(intent)
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        hideStatusBar()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideStatusBar()
        }
    }

    private fun hideStatusBar() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.statusBars())
    }

    private fun applySafeInsets() {
        val baseLeft = binding.contentContainer.paddingLeft
        val baseTop = binding.contentContainer.paddingTop
        val baseRight = binding.contentContainer.paddingRight
        val baseBottom = binding.contentContainer.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.navigationBars() or
                    WindowInsetsCompat.Type.ime()
            )
            binding.contentContainer.setPadding(
                baseLeft + safe.left,
                baseTop + safe.top,
                baseRight + safe.right,
                baseBottom + safe.bottom
            )
            insets
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun setupFormatToggle() {
        updateFormatToggleStyle()
        binding.toggleFormat.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            selectedFormat = when (checkedId) {
                R.id.btnFormatMp3 -> MediaFormat.MP3
                else -> MediaFormat.MP4
            }
            updateFormatToggleStyle()
            setupQualityChips()
        }
    }

    private fun updateFormatToggleStyle() {
        val activeBg = ContextCompat.getColor(this, R.color.accent_primary_dim)
        val inactiveBg = ContextCompat.getColor(this, R.color.bg_input)
        val activeStroke = ContextCompat.getColor(this, R.color.accent_primary)
        val inactiveStroke = ContextCompat.getColor(this, R.color.stroke_subtle)

        val mp4Selected = selectedFormat == MediaFormat.MP4
        binding.btnFormatMp4.backgroundTintList =
            ColorStateList.valueOf(if (mp4Selected) activeBg else inactiveBg)
        binding.btnFormatMp4.strokeColor =
            ColorStateList.valueOf(if (mp4Selected) activeStroke else inactiveStroke)

        binding.btnFormatMp3.backgroundTintList =
            ColorStateList.valueOf(if (!mp4Selected) activeBg else inactiveBg)
        binding.btnFormatMp3.strokeColor =
            ColorStateList.valueOf(if (!mp4Selected) activeStroke else inactiveStroke)
    }

    private fun setupQualityChips() {
        val group = binding.chipGroupQuality
        group.removeAllViews()

        when (selectedFormat) {
            MediaFormat.MP4 -> {
                VideoQuality.entries.forEach { quality ->
                    val chip = createQualityChip(quality.label).apply {
                        id = View.generateViewId()
                        isChecked = quality == selectedVideoQuality
                        setOnCheckedChangeListener { _, isChecked ->
                            if (isChecked) selectedVideoQuality = quality
                        }
                    }
                    group.addView(chip)
                }
            }

            MediaFormat.MP3 -> {
                AudioQuality.entries.forEach { quality ->
                    val chip = createQualityChip(quality.label).apply {
                        id = View.generateViewId()
                        isChecked = quality == selectedAudioQuality
                        setOnCheckedChangeListener { _, isChecked ->
                            if (isChecked) selectedAudioQuality = quality
                        }
                    }
                    group.addView(chip)
                }
            }
        }
    }

    private fun createQualityChip(label: String): Chip {
        return Chip(
            this,
            null,
            com.google.android.material.R.attr.chipStyle
        ).apply {
            text = label
            isCheckable = true
            isCheckedIconVisible = false
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            chipBackgroundColor = ContextCompat.getColorStateList(context, R.color.chip_bg_selector)
            chipStrokeColor = ContextCompat.getColorStateList(context, R.color.chip_stroke_selector)
            chipStrokeWidth = resources.displayMetrics.density
            chipCornerRadius = 12f * resources.displayMetrics.density
        }
    }

    private fun setupRecyclerView() {
        adapter = DownloadAdapter(
            onCancelClick = { item -> DownloadForegroundService.cancel(this, item.id) },
            onOpenClick = { item -> openDownloadedItem(item) }
        )
        binding.rvDownloads.layoutManager = LinearLayoutManager(this)
        binding.rvDownloads.adapter = adapter
        binding.rvDownloads.itemAnimator = null
    }

    private fun setupActions() {
        binding.btnPaste.setOnClickListener {
            val clipboard = getSystemService(ClipboardManager::class.java)
            val text = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (text.isBlank()) {
                Toast.makeText(this, "Буфер обмена пуст", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val extracted = YouTubeUrlParser.extractValidYouTubeUrl(text) ?: text.trim()
            binding.etUrl.setText(extracted)
            binding.tilUrl.error = null
        }

        binding.btnDownload.setOnClickListener {
            val raw = binding.etUrl.text?.toString().orEmpty()
            val validUrl = YouTubeUrlParser.extractValidYouTubeUrl(raw)
            if (validUrl == null) {
                binding.tilUrl.error = "Введите корректную ссылку на YouTube"
                return@setOnClickListener
            }
            binding.tilUrl.error = null
            startDownloadWithPermissions(validUrl)
        }

        binding.btnClearFinished.setOnClickListener {
            DownloadStateStore.clearFinished()
        }

        binding.btnUpdateEngine.setOnClickListener {
            DownloadForegroundService.updateEngine(this)
            Toast.makeText(this, "Проверка обновления yt-dlp...", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startDownloadWithPermissions(url: String) {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.WRITE_EXTERNAL_STORAGE
        }

        if (needed.isNotEmpty()) {
            pendingDownloadUrl = url
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            enqueueDownload(url)
        }
    }

    private fun enqueueDownload(url: String) {
        DownloadForegroundService.enqueue(
            context = this,
            url = url,
            format = selectedFormat,
            videoQuality = selectedVideoQuality,
            audioQuality = selectedAudioQuality
        )
        binding.etUrl.setText("")
        Toast.makeText(
            this,
            "Загрузка запущена в фоне (${selectedFormat.label})",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun openDownloadedItem(item: DownloadItem) {
        val uri = item.savedUri ?: return
        val mime = if (item.format == MediaFormat.MP3) "audio/mpeg" else "video/mp4"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(Intent.createChooser(intent, "Открыть файл"))
        }.onFailure {
            Toast.makeText(
                this,
                "Файл сохранён в ${item.savedLocationText ?: "Download/YTDownloader"}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    DownloadStateStore.items.collect { list ->
                        adapter.submitList(list)
                        binding.tvEmptyState.visibility =
                            if (list.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    DownloadStateStore.engineStatus.collect { msg ->
                        if (!msg.isNullOrBlank()) {
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                            DownloadStateStore.setEngineStatus(null)
                        }
                    }
                }
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val shared = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val extracted = YouTubeUrlParser.extractValidYouTubeUrl(shared) ?: return
        binding.etUrl.setText(extracted)
        binding.tilUrl.error = null
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }
}
