package com.trevornk.ramblr

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** #285: the manifest facts that the platform enforces at runtime on Android 14+. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioFeatureManifestTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val pm get() = ctx.packageManager

    @Suppress("DEPRECATION")
    private fun service(cls: Class<*>) = pm.getServiceInfo(ComponentName(ctx, cls), PackageManager.GET_META_DATA)

    @Test fun `transcription worker is a non exported dataSync service`() {
        val s = service(AudioTranscriptionService::class.java)
        assertFalse(s.exported)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, s.foregroundServiceType)
    }

    @Test fun `recorder is a non exported microphone service`() {
        val s = service(AudioRecorderService::class.java)
        assertFalse(s.exported)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, s.foregroundServiceType)
    }

    @Test fun `typed foreground permissions are declared`() {
        @Suppress("DEPRECATION")
        val requested = pm.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!.toSet()
        assertTrue("android.permission.FOREGROUND_SERVICE_DATA_SYNC" in requested)
        assertTrue("android.permission.FOREGROUND_SERVICE_MICROPHONE" in requested)
        assertTrue("android.permission.FOREGROUND_SERVICE" in requested)
    }

    @Test fun `only scoped opt-in screenshot image permissions are declared and no audio, video, or broad storage permissions exist`() {
        @Suppress("DEPRECATION")
        val requested = pm.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!.toSet()

        val allowedMediaOrStorage = setOf(
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
            "android.permission.READ_EXTERNAL_STORAGE",
        )
        val banned = listOf(
            "READ_MEDIA_AUDIO",
            "READ_MEDIA_VIDEO",
            "WRITE_EXTERNAL_STORAGE",
            "MANAGE_EXTERNAL_STORAGE",
            "ACCESS_MEDIA_LOCATION",
            "QUERY_ALL_PACKAGES",
        )
        banned.forEach { b -> assertFalse(b, requested.any { it.endsWith(b) }) }

        val unexpectedMediaOrStorage = requested.filter { perm ->
            (perm.contains("MEDIA") || perm.contains("STORAGE")) && perm !in allowedMediaOrStorage
        }
        assertTrue(
            "Unexpected media/storage permissions declared: $unexpectedMediaOrStorage",
            unexpectedMediaOrStorage.isEmpty(),
        )

        // Verify directly on keyboard/src/main/AndroidManifest.xml that ONLY the 3 scoped
        // screenshot permissions exist and READ_EXTERNAL_STORAGE is capped at maxSdkVersion="32".
        val repoRoot = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "keyboard/src/main/AndroidManifest.xml").isFile }
        val androidNs = "http://schemas.android.com/apk/res/android"
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(File(repoRoot, "keyboard/src/main/AndroidManifest.xml"))
        val perms = (0 until doc.getElementsByTagName("uses-permission").length)
            .map { doc.getElementsByTagName("uses-permission").item(it) as Element }
        val byName = perms.associateBy { it.getAttributeNS(androidNs, "name") }

        assertTrue("READ_MEDIA_IMAGES must be declared", "android.permission.READ_MEDIA_IMAGES" in byName)
        assertTrue(
            "READ_MEDIA_VISUAL_USER_SELECTED must be declared",
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED" in byName,
        )
        val legacyRead = byName["android.permission.READ_EXTERNAL_STORAGE"]
        assertNotNull("READ_EXTERNAL_STORAGE must be declared for API <= 32", legacyRead)
        assertEquals(
            "READ_EXTERNAL_STORAGE must be capped at maxSdkVersion=32",
            "32",
            legacyRead!!.getAttributeNS(androidNs, "maxSdkVersion"),
        )
        val kbMediaStorageNames = byName.keys.filter { it.contains("MEDIA") || it.contains("STORAGE") }.toSet()
        assertEquals(allowedMediaOrStorage, kbMediaStorageNames)
    }

    @Test fun `share target resolves audio send and is the only new exported surface`() {
        val send = Intent(Intent.ACTION_SEND).setType("audio/mp4").setPackage(ctx.packageName)
        val hits = pm.queryIntentActivities(send, 0).map { it.activityInfo.name }
        assertEquals(listOf(AudioShareActivity::class.java.name), hits)
        assertTrue(pm.getActivityInfo(ComponentName(ctx, AudioShareActivity::class.java), 0).exported)
        assertFalse(pm.getActivityInfo(ComponentName(ctx, AudioFilesActivity::class.java), 0).exported)
        val r = pm.getReceiverInfo(ComponentName(ctx, AudioJobActionReceiver::class.java), 0)
        assertFalse(r.exported)
    }

    @Test fun `share target does not claim non audio shares`() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(ctx.packageName)
        assertTrue(pm.queryIntentActivities(send, 0).none { it.activityInfo.name == AudioShareActivity::class.java.name })
    }
}
