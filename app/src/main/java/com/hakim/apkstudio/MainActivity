package com.hakim.apkstudio

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.hakim.apkstudio.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var compilerEngine: FullApkCompilerEngine
    private val selectedPermissions = ManifestAndPermissionGenerator.ALL_PERMISSIONS.toMutableList()
    private var lastBuiltApk: File? = null

    private var isZipProjectLoaded = false
    private var activeEditableFile: File? = null
    private var projectEditableFiles: List<File> = emptyList()
    private var customManifestXml: String? = null
    private var customIconTempFile: File? = null
    private var suppressSpinnerEvents = false

    private val workspaceRoot by lazy {
        File(Environment.getExternalStorageDirectory(), "DroidForgeProjects/ActiveWorkspace")
    }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importProjectFileOrZip(uri)
        }
    }

    private val iconPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importAppIcon(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        requestStoragePermission()
        compilerEngine = FullApkCompilerEngine(this)

        val modes = listOf("Web / HTML5 App", "Java Native App", "Kotlin Native App")
        binding.spinnerMode.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modes)
        binding.spinnerMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!suppressSpinnerEvents && !isZipProjectLoaded) {
                    initSampleProject()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val orientations = listOf("Auto (Sensor)", "Portrait", "Landscape")
        binding.spinnerOrientation.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, orientations)

        binding.spinnerProjectFiles.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerEvents || projectEditableFiles.isEmpty()) return
                activeEditableFile?.let { prev ->
                    if (prev.exists()) prev.writeText(binding.etCodeEditor.text.toString())
                }
                val chosen = projectEditableFiles.getOrNull(position) ?: return
                activeEditableFile = chosen
                binding.etCodeEditor.setText(chosen.readText())
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        lifecycleScope.launch(Dispatchers.IO) {
            compilerEngine.extractAssetsIfNeeded { msg -> appendLog(msg) }
            withContext(Dispatchers.Main) {
                initSampleProject()
            }
        }

        binding.btnUploadZip.setOnClickListener {
            filePickerLauncher.launch(arrayOf("*/*"))
        }
        binding.btnPickIcon.setOnClickListener {
            iconPickerLauncher.launch(arrayOf("image/*"))
        }
        binding.btnPermissions.setOnClickListener { showPermissionDialog() }
        binding.btnLoadTemplate.setOnClickListener {
            isZipProjectLoaded = false
            activeEditableFile = null
            projectEditableFiles = emptyList()
            customManifestXml = null
            binding.layoutFileSwitcher.visibility = View.GONE
            binding.tvProjectStatus.text = "Mode: Single File Editor (atau Import ZIP / HTML / KT / JAVA)"
            initSampleProject()
            Toast.makeText(this, "Reset ke template single-file", Toast.LENGTH_SHORT).show()
        }
        binding.btnBuild.setOnClickListener { startBuild() }
        binding.btnInstall.setOnClickListener { lastBuiltApk?.let { installApk(it) } }
        binding.btnShare.setOnClickListener { lastBuiltApk?.let { shareApk(it) } }
    }

    private fun importAppIcon(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val iconOut = File(cacheDir, "custom_launcher_icon.png")
                contentResolver.openInputStream(uri)?.use { input ->
                    val bmp = BitmapFactory.decodeStream(input)
                        ?: throw IllegalArgumentException("File gambar tidak valid")
                    val scaled = Bitmap.createScaledBitmap(bmp, 192, 192, true)
                    FileOutputStream(iconOut).use { fos ->
                        scaled.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    }
                }
                customIconTempFile = iconOut
                withContext(Dispatchers.Main) {
                    binding.btnPickIcon.text = "Icon ✓"
                    appendLog("✅ Icon aplikasi kustom terpasang (192x192 PNG).")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "Gagal memuat icon: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun importProjectFileOrZip(uri: Uri) {
        val fileName = getFileNameFromUri(uri) ?: "project.zip"
        val lower = fileName.lowercase()

        if (lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".java") || lower.endsWith(".kt")) {
            lifecycleScope.launch(Dispatchers.IO) {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val modeIdx = when {
                    lower.endsWith(".html") || lower.endsWith(".htm") -> 0
                    lower.endsWith(".java") -> 1
                    else -> 2
                }
                withContext(Dispatchers.Main) {
                    isZipProjectLoaded = false
                    activeEditableFile = null
                    projectEditableFiles = emptyList()
                    customManifestXml = null
                    binding.layoutFileSwitcher.visibility = View.GONE
                    suppressSpinnerEvents = true
                    binding.spinnerMode.setSelection(modeIdx)
                    suppressSpinnerEvents = false
                    binding.etCodeEditor.setText(text)
                    val cleanName = fileName.substringBeforeLast(".").replace(Regex("[^A-Za-z0-9]"), "")
                    if (cleanName.isNotBlank()) binding.etAppName.setText(cleanName)
                    binding.tvProjectStatus.text = "File Tunggal Dimuat: $fileName"
                    appendLog("✅ File $fileName dimuat ke editor.")
                }
            }
            return
        }

        binding.tvBuildLog.text = "Mengimpor file ZIP: $fileName...\n"
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val extractTemp = File(cacheDir, "zip_extract_temp").apply {
                    deleteRecursively()
                    mkdirs()
                }
                val destCanonical = extractTemp.canonicalPath + File.separator

                contentResolver.openInputStream(uri)?.use { input ->
                    ZipInputStream(input).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val outFile = File(extractTemp, entry.name)
                            if (!outFile.canonicalPath.startsWith(destCanonical)) {
                                throw SecurityException("Invalid ZIP entry: ${entry.name}")
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                } ?: throw IllegalStateException("Gagal membuka file ZIP")

                var contentRoot = extractTemp
                val children = extractTemp.listFiles()?.filter { !it.name.startsWith("__MACOSX") } ?: emptyList()
                if (children.size == 1 && children[0].isDirectory) {
                    contentRoot = children[0]
                }
                val androidStudioMain = File(contentRoot, "app/src/main")
                if (androidStudioMain.exists() && androidStudioMain.isDirectory) {
                    contentRoot = androidStudioMain
                }

                workspaceRoot.deleteRecursively()
                workspaceRoot.mkdirs()
                customManifestXml = null

                val allFiles = contentRoot.walkTopDown().filter { it.isFile }.toList()
                val totalFiles = allFiles.size

                val rootIndexHtml = File(contentRoot, "index.html")
                val nestedWwwIndexHtml = File(contentRoot, "www/index.html")
                val assetsWwwIndexHtml = File(contentRoot, "assets/www/index.html")
                val hasKt = allFiles.any { it.name.endsWith(".kt") }
                val hasJava = allFiles.any { it.name.endsWith(".java") }

                var detectedModeIndex = 0
                var detectedPkg = binding.etPackageName.text.toString().ifBlank { "com.hakim.myapp" }

                if (assetsWwwIndexHtml.exists()) {
                    val wwwDir = File(workspaceRoot, "www").apply { mkdirs() }
                    File(contentRoot, "assets/www").copyRecursively(wwwDir, overwrite = true)
                    detectedModeIndex = 0
                } else if (nestedWwwIndexHtml.exists()) {
                    contentRoot.copyRecursively(workspaceRoot, overwrite = true)
                    detectedModeIndex = 0
                } else if (rootIndexHtml.exists()) {
                    val wwwDir = File(workspaceRoot, "www").apply { mkdirs() }
                    contentRoot.copyRecursively(wwwDir, overwrite = true)
                    detectedModeIndex = 0
                } else if (hasKt || hasJava) {
                    detectedModeIndex = if (hasKt) 2 else 1
                    val srcRoot = File(workspaceRoot, "src").apply { mkdirs() }
                    val resRoot = File(workspaceRoot, "res").apply { mkdirs() }
                    val assetsRoot = File(workspaceRoot, "assets").apply { mkdirs() }
                    val libsRoot = File(workspaceRoot, "libs").apply { mkdirs() }
                    val jniRoot = File(workspaceRoot, "jniLibs").apply { mkdirs() }

                    File(contentRoot, "AndroidManifest.xml").takeIf { it.exists() }?.let {
                        customManifestXml = it.readText()
                    }

                    val existingSrc = File(contentRoot, "src")
                    val existingJava = File(contentRoot, "java")
                    if (existingSrc.exists() && existingSrc.isDirectory) {
                        existingSrc.copyRecursively(srcRoot, overwrite = true)
                    } else if (existingJava.exists() && existingJava.isDirectory) {
                        existingJava.copyRecursively(srcRoot, overwrite = true)
                    } else {
                        allFiles.forEach { file ->
                            when {
                                file.name.endsWith(".kt") || file.name.endsWith(".java") -> {
                                    val text = file.readText()
                                    val pkgMatch = Regex("^\\s*package\\s+([a-zA-Z0-9_.]+)", RegexOption.MULTILINE).find(text)
                                    val filePkg = pkgMatch?.groupValues?.get(1) ?: detectedPkg
                                    val targetDir = File(srcRoot, filePkg.replace(".", "/")).apply { mkdirs() }
                                    file.copyTo(File(targetDir, file.name), overwrite = true)
                                }
                                file.name.endsWith(".jar") -> {
                                    file.copyTo(File(libsRoot, file.name), overwrite = true)
                                }
                            }
                        }
                    }

                    File(contentRoot, "res").takeIf { it.exists() }?.copyRecursively(resRoot, overwrite = true)
                    File(contentRoot, "assets").takeIf { it.exists() }?.copyRecursively(assetsRoot, overwrite = true)
                    File(contentRoot, "libs").takeIf { it.exists() }?.copyRecursively(libsRoot, overwrite = true)
                    File(contentRoot, "jniLibs").takeIf { it.exists() }?.copyRecursively(jniRoot, overwrite = true)
                } else {
                    throw IllegalArgumentException("ZIP tidak berisi index.html maupun file .java / .kt!")
                }

                val editableExts = setOf("html", "htm", "js", "css", "kt", "java", "xml", "json")
                val editableList = workspaceRoot.walkTopDown()
                    .filter { it.isFile && it.extension.lowercase() in editableExts && it.name != "AndroidManifest.xml" }
                    .sortedWith(compareBy({
                        when {
                            it.name == "index.html" -> 0
                            it.name.startsWith("MainActivity.") -> 1
                            else -> 2
                        }
                    }, { it.relativeTo(workspaceRoot).path }))
                    .toList()

                val primaryFile = editableList.firstOrNull()
                val primaryText = primaryFile?.readText() ?: ""
                if (detectedModeIndex != 0) {
                    val pkgMatch = Regex("^\\s*package\\s+([a-zA-Z0-9_.]+)", RegexOption.MULTILINE).find(primaryText)
                    if (pkgMatch != null) detectedPkg = pkgMatch.groupValues[1]
                }

                extractTemp.deleteRecursively()

                withContext(Dispatchers.Main) {
                    isZipProjectLoaded = true
                    projectEditableFiles = editableList
                    activeEditableFile = primaryFile

                    suppressSpinnerEvents = true
                    binding.spinnerMode.setSelection(detectedModeIndex)
                    if (editableList.isNotEmpty()) {
                        val relNames = editableList.map { it.relativeTo(workspaceRoot).path }
                        binding.spinnerProjectFiles.adapter = ArrayAdapter(
                            this@MainActivity,
                            android.R.layout.simple_spinner_dropdown_item,
                            relNames
                        )
                        binding.layoutFileSwitcher.visibility = View.VISIBLE
                    } else {
                        binding.layoutFileSwitcher.visibility = View.GONE
                    }
                    suppressSpinnerEvents = false

                    binding.etPackageName.setText(detectedPkg)
                    val cleanAppName = fileName.substringBeforeLast(".").replace(Regex("[^A-Za-z0-9]"), "")
                    if (cleanAppName.isNotBlank()) {
                        binding.etAppName.setText(cleanAppName)
                    }
                    binding.etCodeEditor.setText(primaryText)

                    val modeLabel = when (detectedModeIndex) {
                        0 -> "Web / HTML5"
                        1 -> "Java Native"
                        else -> "Kotlin Native"
                    }
                    binding.tvProjectStatus.text = "ZIP Aktif: $fileName ($totalFiles file | Mode: $modeLabel)"
                    appendLog("✅ Berhasil mengekstrak $totalFiles file dari $fileName.")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    appendLog("❌ Gagal impor ZIP: ${e.message}")
                    Toast.makeText(this@MainActivity, "Gagal impor ZIP: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun getFileNameFromUri(uri: Uri): String? {
        var name: String? = null
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx != -1 && cursor.moveToFirst()) {
                name = cursor.getString(idx)
            }
        }
        return name ?: uri.lastPathSegment?.substringAfterLast("/")
    }

    private fun initSampleProject() {
        val pkg = binding.etPackageName.text.toString().ifBlank { "com.hakim.myapp" }
        when (binding.spinnerMode.selectedItemPosition) {
            0 -> {
                binding.etCodeEditor.setText(
                    """
<!DOCTYPE html>
<html>
<head>
  <meta name="viewport" content="width=device-width, initial-scale=1.0, user-scalable=no">
  <style>
    body { background: #0D1015; color: #00E5FF; font-family: sans-serif; text-align: center; padding-top: 60px; }
    button { padding: 14px 26px; font-size: 16px; font-weight: bold; background: #00E5FF; color: #000; border: none; border-radius: 8px; }
  </style>
</head>
<body>
  <h1>DroidForge Web-to-APK</h1>
  <p>Siap jalan offline dengan semua izin perangkat aktif.</p>
  <button onclick="alert('Berhasil jalan di Android!')">Tes Interaksi</button>
</body>
</html>
                    """.trimIndent()
                )
            }
            1 -> {
                binding.etCodeEditor.setText(
                    """
package $pkg;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;
import android.view.Gravity;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView tv = new TextView(this);
        tv.setText("Halo dari Java Native APK Compiler!");
        tv.setTextSize(20f);
        tv.setGravity(Gravity.CENTER);
        setContentView(tv);
    }
}
                    """.trimIndent()
                )
            }
            2 -> {
                binding.etCodeEditor.setText(
                    """
package $pkg

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import android.view.Gravity

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tv = TextView(this).apply {
            text = "Halo dari Kotlin Native APK Compiler!"
            textSize = 20f
            gravity = Gravity.CENTER
        }
        setContentView(tv)
    }
}
                    """.trimIndent()
                )
            }
        }
    }

    private fun startBuild() {
        val pkg = binding.etPackageName.text.toString().trim()
        val appName = binding.etAppName.text.toString().trim()
        val code = binding.etCodeEditor.text.toString()
        val modeIndex = binding.spinnerMode.selectedItemPosition
        val orientation = when (binding.spinnerOrientation.selectedItemPosition) {
            1 -> "portrait"
            2 -> "landscape"
            else -> "unspecified"
        }
        val fullscreen = binding.cbFullscreen.isChecked

        if (pkg.isBlank() || appName.isBlank()) {
            Toast.makeText(this, "Isi Nama Aplikasi & Package Name!", Toast.LENGTH_SHORT).show()
            return
        }

        binding.btnBuild.isEnabled = false
        binding.btnInstall.isEnabled = false
        binding.btnShare.isEnabled = false
        binding.tvBuildLog.text = "Memulai proses build...\n"

        lifecycleScope.launch(Dispatchers.IO) {
            val mode = when (modeIndex) {
                0 -> FullApkCompilerEngine.ProjectMode.WEB_HTML
                1 -> FullApkCompilerEngine.ProjectMode.JAVA_NATIVE
                else -> FullApkCompilerEngine.ProjectMode.KOTLIN_NATIVE
            }

            if (isZipProjectLoaded) {
                activeEditableFile?.let { target ->
                    if (target.exists()) {
                        target.writeText(code)
                    }
                }
                if (mode == FullApkCompilerEngine.ProjectMode.WEB_HTML) {
                    File(workspaceRoot, "src").deleteRecursively()
                }
            } else {
                workspaceRoot.deleteRecursively()
                workspaceRoot.mkdirs()
                when (mode) {
                    FullApkCompilerEngine.ProjectMode.WEB_HTML -> {
                        val wwwDir = File(workspaceRoot, "www").apply { mkdirs() }
                        File(wwwDir, "index.html").writeText(code)
                    }
                    FullApkCompilerEngine.ProjectMode.JAVA_NATIVE -> {
                        val pkgDir = File(workspaceRoot, "src/${pkg.replace(".", "/")}").apply { mkdirs() }
                        File(pkgDir, "MainActivity.java").writeText(code)
                    }
                    FullApkCompilerEngine.ProjectMode.KOTLIN_NATIVE -> {
                        val pkgDir = File(workspaceRoot, "src/${pkg.replace(".", "/")}").apply { mkdirs() }
                        File(pkgDir, "MainActivity.kt").writeText(code)
                    }
                }
            }

            customIconTempFile?.takeIf { it.exists() }?.let { iconFile ->
                val mipmapDir = File(workspaceRoot, "res/mipmap-xxhdpi").apply { mkdirs() }
                iconFile.copyTo(File(mipmapDir, "ic_launcher.png"), overwrite = true)
            }

            val outputDir = File(Environment.getExternalStorageDirectory(), "DroidForgeProjects/OutputAPK").apply { mkdirs() }
            val outputApk = File(outputDir, "${appName.replace(Regex("[^A-Za-z0-9_-]"), "_")}_signed.apk")

            val success = compilerEngine.build(
                projectDir = workspaceRoot,
                mode = mode,
                packageName = pkg,
                appName = appName,
                selectedPermissions = selectedPermissions,
                screenOrientation = orientation,
                fullscreen = fullscreen,
                customManifestXml = customManifestXml,
                outputApk = outputApk,
                onLog = { appendLog(it) }
            )

            withContext(Dispatchers.Main) {
                binding.btnBuild.isEnabled = true
                if (success && outputApk.exists()) {
                    lastBuiltApk = outputApk
                    binding.btnInstall.isEnabled = true
                    binding.btnShare.isEnabled = true
                    Toast.makeText(this@MainActivity, "APK Siap Diinstal!", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showPermissionDialog() {
        val allPerms = ManifestAndPermissionGenerator.ALL_PERMISSIONS.toTypedArray()
        val checkedItems = BooleanArray(allPerms.size) { selectedPermissions.contains(allPerms[it]) }

        AlertDialog.Builder(this)
            .setTitle("Pilih Izin Aplikasi (${selectedPermissions.size} aktif)")
            .setMultiChoiceItems(allPerms, checkedItems) { _, which, isChecked ->
                val perm = allPerms[which]
                if (isChecked && !selectedPermissions.contains(perm)) {
                    selectedPermissions.add(perm)
                } else if (!isChecked) {
                    selectedPermissions.remove(perm)
                }
            }
            .setPositiveButton("Simpan") { _, _ ->
                binding.btnPermissions.text = "Izin (${selectedPermissions.size})"
            }
            .setNeutralButton("Pilih Semua") { _, _ ->
                selectedPermissions.clear()
                selectedPermissions.addAll(allPerms)
                binding.btnPermissions.text = "Izin (${selectedPermissions.size})"
            }
            .show()
    }

    private fun installApk(apkFile: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.provider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun shareApk(apkFile: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.provider", apkFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Bagikan File APK"))
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }
    }

    private fun appendLog(text: String) {
        runOnUiThread {
            binding.tvBuildLog.append("$text\n")
            binding.scrollLog.post {
                binding.scrollLog.fullScroll(View.FOCUS_DOWN)
            }
        }
    }
}
