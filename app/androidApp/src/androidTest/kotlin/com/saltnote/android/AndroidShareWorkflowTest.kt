package com.saltnote.android

import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.SystemClock
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import com.saltnote.bridge.AndroidSecretVault
import com.saltnote.bridge.InboxItemViewDto
import com.saltnote.bridge.InboxKindDto
import com.saltnote.bridge.LocalSyncPrefsDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.openSaltNoteClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class AndroidShareWorkflowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun systemShareClassifiesTextAndWebClipsAndPersistsThemForTheMainApp() = withSmokeVault { client ->
        val subject = "Lecture ${UUID.randomUUID()}"
        val text = "Check the enthalpy calculation"
        val link = "https://example.test/lecture/${UUID.randomUUID()}"
        val plain = shareAndAwait(client, Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }, "$subject\n$text")
        val clip = shareAndAwait(client, Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, link)
        }, link)

        assertEquals(InboxKindDto.QuickText, plain.kind)
        assertEquals(InboxKindDto.WebClip, clip.kind)
        val main = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        try {
            assertTrue(main is MainActivity)
            val reopened = openSaltNoteClient(client.vaultPath, "Android smoke", AndroidSecretVault(context))
            val saved = reopened.listInboxItems().associateBy { it.inboxId }
            assertEquals(plain.textNote, saved.getValue(plain.inboxId).textNote)
            assertEquals(clip.kind, saved.getValue(clip.inboxId).kind)
        } finally {
            instrumentation.runOnMainSync { main.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    @Test
    fun systemPhotoShareMakesTheImageAndThumbnailReadableInTheVault() = withSmokeVault { client ->
        val caption = "Museum board ${UUID.randomUUID()}"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "saltnote-smoke-${UUID.randomUUID()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val photo = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        try {
            val bitmap = Bitmap.createBitmap(80, 48, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.rgb(64, 124, 141))
                requireNotNull(resolver.openOutputStream(photo)).use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                bitmap.recycle()
            }
            resolver.update(photo, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)

            val captured = shareAndAwait(client, Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, photo)
                putExtra(Intent.EXTRA_TEXT, caption)
                clipData = ClipData.newUri(resolver, "Museum board", photo)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, caption)
            assertEquals(InboxKindDto.PhotoNote, captured.kind)
            val vault = File(client.vaultPath)
            for (path in listOf(captured.primaryAssetPath, captured.thumbAssetPath)) {
                val asset = vault.resolve(requireNotNull(path))
                val decoded = BitmapFactory.decodeFile(asset.absolutePath)
                assertNotNull("Expected a readable image at $path", decoded)
                decoded?.recycle()
            }
        } finally {
            resolver.delete(photo, null, null)
        }
    }

    private fun withSmokeVault(test: (SaltNoteClient) -> Unit) {
        check(context.packageName == "com.saltnote.alpha.smoke") { "Android smoke tests require the isolated APK" }
        val client = SaltClientRegistry.getOrOpen(context)
        client.saveSyncPrefs(LocalSyncPrefsDto(lanAutoStart = false, autoSyncOnCapture = false, autoSyncOnEdit = false))
        client.ensureWelcomePage()
        val existingIds = client.listInboxItems(includeArchived = true).map { it.inboxId }.toSet()
        try {
            test(client)
        } finally {
            for (item in client.listInboxItems(includeArchived = true)) {
                if (item.inboxId !in existingIds) client.deleteInboxItem(item.inboxId)
            }
            client.flushDeltas()
        }
    }

    private fun shareAndAwait(client: SaltNoteClient, intent: Intent, expectedText: String): InboxItemViewDto {
        intent.setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        assertEquals(ShareIngestActivity::class.java.name, intent.resolveActivity(context.packageManager)?.className)
        val previousTick = SaltClientRegistry.ingestTick.value
        context.startActivity(intent)
        val deadline = SystemClock.elapsedRealtime() + 8_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (SaltClientRegistry.ingestTick.value > previousTick) {
                val item = client.listInboxItems().firstOrNull { it.textNote == expectedText }
                if (item != null) return item
            }
            SystemClock.sleep(25)
        }
        error("The share did not reach the vault: $expectedText")
    }
}
