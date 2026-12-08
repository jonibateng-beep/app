package com.hakim.apkstudio

import android.content.Context
import dalvik.system.DexClassLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.PrintStream
import java.io.PrintWriter
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class FullApkCompilerEngine(private val context: Context) {

    enum class ProjectMode { WEB_HTML, JAVA_NATIVE, KOTLIN_NATIVE }

    private val nativeLibDir = context.applicationInfo.nativeLibraryDir
    private val toolsDir = File(context.filesDir, "compiler_tools").apply { mkdirs() }
    private val workDir = File(context.filesDir, "build_workspace")
    private val loaderCache = ConcurrentHashMap<String, DexClassLoader>()

    fun extractAssetsIfNeeded(onLog: (String) -> Unit) {
        val requiredAssets = listOf(
            "android.jar",
            "ecj.jar",
            "kotlin-compiler.jar",
            "kotlin-stdlib.jar",
            "d8.jar",
            "apksigner.jar",
            "debug.keystore"
        )
        for (assetName in requiredAssets) {
            val outFile = File(toolsDir, assetName)
            if (!outFile.exists() || outFile.length() == 0L) {
                try {
                    onLog("Mengekstrak tool: $assetName...")
                    context.assets.open("tools/$assetName").use { input ->
                        FileOutputStream(outFile).use { output -> input.copyTo(output) }
                    }
                } catch (e: Exception) {
                    onLog("PERINGATAN: Asset tools/$assetName tidak ditemukan!")
                }
            }
        }
        val aapt2File = File(nativeLibDir, "libaapt2.so")
        if (aapt2File.exists()) {
            aapt2File.setExecutable(true, false)
            onLog("✅ Native AAPT2 aktif (${aapt2File.length() / 1024} KB).")
        } else {
            onLog("❌ PERINGATAN: libaapt2.so tidak ditemukan di $nativeLibDir!")
        }
    }

    fun build(
        projectDir: File,
        mode: ProjectMode,
        packageName: String,
        appName: String,
        selectedPermissions: List<String>,
        screenOrientation: String,
        fullscreen: Boolean,
        customManifestXml: String?,
        outputApk: File,
        onLog: (String) -> Unit
    ): Boolean {
        return try {
            workDir.deleteRecursively()
            workDir.mkdirs()

            val aapt2File = File(nativeLibDir, "libaapt2.so")
            if (!aapt2File.exists()) {
                throw IllegalStateException("Binary libaapt2.so tidak ditemukan di $nativeLibDir!")
            }
            aapt2File.setExecutable(true, false)

            val aapt2 = aapt2File.absolutePath
            val androidJar = File(toolsDir, "android.jar").absolutePath
            val kotlinStdlib = File(toolsDir, "kotlin-stdlib.jar")

            val resDir = File(projectDir, "res").apply { mkdirs() }
            val srcDir = File(projectDir, "src").apply { mkdirs() }
            val libsDir = File(projectDir, "libs").apply { mkdirs() }
            val manifestFile = File(projectDir, "AndroidManifest.xml")
            val hasCustomIcon = File(resDir, "mipmap-xxhdpi/ic_launcher.png").exists()

            onLog("[1/6] Menyiapkan AndroidManifest & Permissions (${selectedPermissions.size} izin)...")
            ManifestAndPermissionGenerator.generateOrMergeManifest(
                targetFile = manifestFile,
                existingCustomManifest = customManifestXml,
                packageName = packageName,
                appName = appName,
                versionCode = 1,
                versionName = "1.0",
                selectedPermissions = selectedPermissions,
                screenOrientation = screenOrientation,
                fullscreen = fullscreen,
                hasCustomIcon = hasCustomIcon
            )

            if (mode == ProjectMode.WEB_HTML) {
                onLog("[1b/6] Menginjeksi WebView Hybrid Wrapper & Auto Runtime Permission...")
                ManifestAndPermissionGenerator.generateWebHybridMainActivity(srcDir, packageName, fullscreen)
            }

            onLog("[2/6] AAPT2 Compiling Resources...")
            val compiledRes = File(workDir, "compiled_res.zip")
            if (resDir.walkTopDown().any { it.isFile }) {
                runProcess(
                    listOf(aapt2, "compile", "--dir", resDir.absolutePath, "-o", compiledRes.absolutePath),
                    onLog
                )
            }

            onLog("[3/6] AAPT2 Linking Manifest & Generating R.java...")
            val genDir = File(workDir, "gen").apply { mkdirs() }
            val baseApk = File(workDir, "base.apk")
            val linkCmd = mutableListOf(
                aapt2, "link",
                "-I", androidJar,
                "--manifest", manifestFile.absolutePath,
                "--java", genDir.absolutePath,
                "-o", baseApk.absolutePath,
                "--auto-add-overlay"
            )
            if (compiledRes.exists()) {
                linkCmd.addAll(listOf("-R", compiledRes.absolutePath))
            }
            runProcess(linkCmd, onLog)

            val jarMap = LinkedHashMap<String, File>()
            collectFiles(libsDir, ".jar").forEach { jarMap[it.name] = it }
            if (mode == ProjectMode.KOTLIN_NATIVE && kotlinStdlib.exists()) {
                jarMap.putIfAbsent(kotlinStdlib.name, kotlinStdlib)
            }
            val externalJars = jarMap.values.toList()
            val classpathStr = (listOf(androidJar) + externalJars.map { it.absolutePath })
                .joinToString(File.pathSeparator)

            val classesDir = File(workDir, "classes").apply { mkdirs() }
            val ktFiles = collectFiles(srcDir, ".kt")
            val javaFiles = collectFiles(srcDir, ".java") + collectFiles(genDir, ".java")

            if (ktFiles.isNotEmpty()) {
                onLog("[4A/6] Compiling ${ktFiles.size} file Kotlin (.kt)...")
                val ktArgs = mutableListOf(
                    "-classpath", classpathStr,
                    "-d", classesDir.absolutePath,
                    "-jvm-target", "1.8",
                    "-no-stdlib",
                    "-no-reflect",
                    "-Xuse-fast-jar-file-system"
                ).apply {
                    addAll(ktFiles.map { it.absolutePath })
                    addAll(javaFiles.map { it.absolutePath })
                }
                compileKotlinInProcess(ktArgs.toTypedArray(), onLog)
            }

            if (javaFiles.isNotEmpty()) {
                onLog("[4B/6] Compiling ${javaFiles.size} file Java (.java)...")
                val javaCp = classpathStr + File.pathSeparator + classesDir.absolutePath
                val ecjArgs = mutableListOf(
                    "-1.8",
                    "-nowarn",
                    "-classpath", javaCp,
                    "-d", classesDir.absolutePath
                ).apply { addAll(javaFiles.map { it.absolutePath }) }
                compileJavaInProcess(ecjArgs.toTypedArray(), onLog)
            }

            onLog("[5/6] Converting Bytecode ke DEX (MultiDex)...")
            val dexDir = File(workDir, "dex").apply { mkdirs() }
            val classFiles = collectFiles(classesDir, ".class")
            if (classFiles.isEmpty()) {
                throw IllegalStateException("Tidak ada file .class yang dihasilkan dari kompilasi!")
            }
            val d8Args = mutableListOf(
                "--min-api", "24",
                "--lib", androidJar,
                "--output", dexDir.absolutePath
            ).apply {
                addAll(classFiles.map { it.absolutePath })
                addAll(externalJars.map { it.absolutePath })
            }
            runD8InProcess(d8Args.toTypedArray())

            val mergedApk = File(workDir, "merged.apk")
            packApkContents(
                baseApk = baseApk,
                dexDir = dexDir,
                projectAssetsDir = File(projectDir, "assets"),
                projectJniDir = File(projectDir, "jniLibs"),
                webSourceDir = if (mode == ProjectMode.WEB_HTML) File(projectDir, "www") else null,
                targetApk = mergedApk
            )

            onLog("[6/6] Menandatangani APK (V1/V2/V3 Signature)...")
            outputApk.parentFile?.mkdirs()
            signApkInProcess(mergedApk, outputApk)

            onLog("\n✅ BUILD SUKSES (${outputApk.length() / 1024} KB)!\nSiap diinstal: ${outputApk.absolutePath}")
            true
        } catch (e: Exception) {
            onLog("\n❌ BUILD GAGAL: ${e.message}")
            e.printStackTrace()
            false
        }
    }

    private fun getToolLoader(jarName: String): DexClassLoader {
        return loaderCache.getOrPut(jarName) {
            val jarFile = File(toolsDir, jarName)
            if (!jarFile.exists()) throw IllegalStateException("File tool $jarName tidak ditemukan!")
            val optDir = File(context.codeCacheDir, "dex_opt_$jarName").apply { mkdirs() }
            DexClassLoader(jarFile.absolutePath, optDir.absolutePath, null, javaClass.classLoader)
        }
    }

    private inline fun <T> withContextClassLoader(loader: ClassLoader, block: () -> T): T {
        val thread = Thread.currentThread()
        val previous = thread.contextClassLoader
        thread.contextClassLoader = loader
        return try {
            block()
        } finally {
            thread.contextClassLoader = previous
        }
    }

    private fun compileJavaInProcess(args: Array<String>, onLog: (String) -> Unit) {
        val loader = getToolLoader("ecj.jar")
        withContextClassLoader(loader) {
            val mainCls = loader.loadClass("org.eclipse.jdt.internal.compiler.batch.Main")
            val progCls = loader.loadClass("org.eclipse.jdt.core.compiler.CompilationProgress")
            val outBuf = ByteArrayOutputStream()
            val errBuf = ByteArrayOutputStream()
            val ctor = mainCls.getConstructor(
                PrintWriter::class.java,
                PrintWriter::class.java,
                Boolean::class.javaPrimitiveType,
                Map::class.java,
                progCls
            )
            val instance = ctor.newInstance(PrintWriter(outBuf, true), PrintWriter(errBuf, true), false, null, null)
            val compileMethod = mainCls.getMethod("compile", Array<String>::class.java)
            val ok = compileMethod.invoke(instance, args as Any) as Boolean
            val errStr = errBuf.toString()
            if (errStr.isNotBlank()) onLog(errStr)
            if (!ok) throw RuntimeException("Kompilasi Java gagal:\n$errStr")
        }
    }

    private fun compileKotlinInProcess(args: Array<String>, onLog: (String) -> Unit) {
        val loader = getToolLoader("kotlin-compiler.jar")
        withContextClassLoader(loader) {
            val compilerCls = loader.loadClass("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler")
            val compiler = compilerCls.getConstructor().newInstance()
            val errBuf = ByteArrayOutputStream()
            val execMethod = compilerCls.getMethod("exec", PrintStream::class.java, Array<String>::class.java)
            val exitCode = execMethod.invoke(compiler, PrintStream(errBuf, true), args as Any)
            val errStr = errBuf.toString()
            if (errStr.isNotBlank()) onLog(errStr)
            if (exitCode.toString() != "OK") throw RuntimeException("Kompilasi Kotlin gagal ($exitCode):\n$errStr")
        }
    }

    private fun runD8InProcess(args: Array<String>) {
        val loader = getToolLoader("d8.jar")
        withContextClassLoader(loader) {
            val d8Cls = loader.loadClass("com.android.tools.r8.D8")
            val cmdCls = loader.loadClass("com.android.tools.r8.D8Command")
            val originCls = loader.loadClass("com.android.tools.r8.origin.Origin")
            val rootOrigin = originCls.getMethod("root").invoke(null)
            val builder = cmdCls.getMethod("parse", Array<String>::class.java, originCls).invoke(null, args as Any, rootOrigin)
            val cmd = builder.javaClass.getMethod("build").invoke(builder)
            d8Cls.getMethod("run", cmdCls).invoke(null, cmd)
        }
    }

    private fun signApkInProcess(inputApk: File, outputApk: File) {
        val ksFile = File(toolsDir, "debug.keystore")
        val ks = KeyStore.getInstance("JKS")
        ksFile.inputStream().use { ks.load(it, "android".toCharArray()) }
        val privateKey = ks.getKey("androiddebugkey", "android".toCharArray()) as PrivateKey
        val cert = ks.getCertificate("androiddebugkey") as X509Certificate

        val loader = getToolLoader("apksigner.jar")
        withContextClassLoader(loader) {
            val signerCls = loader.loadClass("com.android.apksig.ApkSigner")
            val signerBuilderCls = loader.loadClass("com.android.apksig.ApkSigner\$Builder")
            val configBuilderCls = loader.loadClass("com.android.apksig.ApkSigner\$SignerConfig\$Builder")

            val cfgBuilder = configBuilderCls.getConstructor(
                String::class.java,
                PrivateKey::class.java,
                List::class.java
            ).newInstance("CERT", privateKey, listOf(cert))
            val signerConfig = configBuilderCls.getMethod("build").invoke(cfgBuilder)

            val builder = signerBuilderCls.getConstructor(List::class.java).newInstance(listOf(signerConfig))
            signerBuilderCls.getMethod("setInputApk", File::class.java).invoke(builder, inputApk)
            signerBuilderCls.getMethod("setOutputApk", File::class.java).invoke(builder, outputApk)
            signerBuilderCls.getMethod("setV1SigningEnabled", Boolean::class.javaPrimitiveType).invoke(builder, true)
            signerBuilderCls.getMethod("setV2SigningEnabled", Boolean::class.javaPrimitiveType).invoke(builder, true)
            signerBuilderCls.getMethod("setV3SigningEnabled", Boolean::class.javaPrimitiveType).invoke(builder, true)

            val apkSigner = signerBuilderCls.getMethod("build").invoke(builder)
            signerCls.getMethod("sign").invoke(apkSigner)
        }
    }

    private fun packApkContents(
        baseApk: File,
        dexDir: File,
        projectAssetsDir: File,
        projectJniDir: File,
        webSourceDir: File?,
        targetApk: File
    ) {
        val addedEntries = HashSet<String>()
        ZipOutputStream(FileOutputStream(targetApk)).use { zos ->
            ZipInputStream(baseApk.inputStream()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (addedEntries.add(entry.name)) {
                        zos.putNextEntry(ZipEntry(entry.name))
                        zis.copyTo(zos)
                        zos.closeEntry()
                    }
                    entry = zis.nextEntry
                }
            }
            dexDir.listFiles { f -> f.name.endsWith(".dex") }?.forEach { dexFile ->
                if (addedEntries.add(dexFile.name)) {
                    zos.putNextEntry(ZipEntry(dexFile.name))
                    dexFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            if (projectAssetsDir.exists()) {
                projectAssetsDir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val rel = "assets/" + file.relativeTo(projectAssetsDir).path.replace("\\", "/")
                    if (addedEntries.add(rel)) {
                        zos.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
            if (projectJniDir.exists()) {
                projectJniDir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val rel = "lib/" + file.relativeTo(projectJniDir).path.replace("\\", "/")
                    if (addedEntries.add(rel)) {
                        zos.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
            if (webSourceDir != null && webSourceDir.exists()) {
                webSourceDir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val rel = "assets/www/" + file.relativeTo(webSourceDir).path.replace("\\", "/")
                    if (addedEntries.add(rel)) {
                        zos.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
        }
    }

    private fun runProcess(cmd: List<String>, onLog: (String) -> Unit) {
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        val proc = pb.start()
        proc.inputStream.bufferedReader().forEachLine { onLog("  > $it") }
        val code = proc.waitFor()
        if (code != 0) throw RuntimeException("Proses gagal dengan kode: $code")
    }

    private fun collectFiles(dir: File, ext: String): List<File> {
        if (!dir.exists()) return emptyList()
        return dir.walkTopDown().filter { it.isFile && it.name.endsWith(ext) }.toList()
    }
}
