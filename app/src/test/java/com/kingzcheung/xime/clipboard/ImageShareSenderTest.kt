package com.kingzcheung.xime.clipboard

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class ImageShareSenderTest {
    private val context = mock<Context>()
    private val pm = mock<PackageManager>()
    private val resolver = mock<ContentResolver>()
    private val uri = mock<Uri>()
    private val clip = mock<ClipData>()
    private val chooser = mock<Intent>()
    private val target = "com.tencent.mobileqq"
    private val mime = "image/png"
    private val activity = ActivityInfo().apply {
        packageName = target
        exported = true
    }
    private val receiver = ResolveInfo().apply { activityInfo = activity }

    @Before fun setUp() {
        whenever(context.packageName).thenReturn("ime.owner")
        whenever(context.packageManager).thenReturn(pm)
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(pm.queryIntentActivities(any(), eq(PackageManager.MATCH_DEFAULT_ONLY))).thenReturn(listOf(receiver))
    }

    @Test fun rejectsEmptySelfAndPhraseBeforeQueryAndIgnoresPrivateReceivers() {
        for (pkg in listOf(null, " ", "ime.owner", "com.miui.phrase")) {
            assertFalse(ImageShareSender.canShareToPackage(context, pkg, mime))
        }
        verifyNoInteractions(pm)
        activity.exported = false
        assertFalse(ImageShareSender.canShareToPackage(context, target, mime))
        activity.exported = true
        assertTrue(ImageShareSender.canShareToPackage(context, target, mime))
        whenever(pm.queryIntentActivities(any(), eq(PackageManager.MATCH_DEFAULT_ONLY))).thenThrow(SecurityException())
        assertFalse(ImageShareSender.canShareToPackage(context, target, mime))
    }

    private fun withIntents(block: (List<Intent>, List<Any?>) -> Unit) {
        val constructors = mutableListOf<Any?>()
        Mockito.mockConstruction(Intent::class.java) { _, args ->
            constructors.add(args.arguments().firstOrNull())
        }.use { intents ->
            Mockito.mockStatic(ClipData::class.java).use { clips ->
                clips.`when`<ClipData> { ClipData.newUri(eq(resolver), any(), eq(uri)) }.thenReturn(clip)
                Mockito.mockStatic(Intent::class.java).use { actions ->
                    actions.`when`<Intent> { Intent.createChooser(any(), eq("分享图片")) }.thenAnswer {
                        assertSame(intents.constructed().first(), it.getArgument<Intent>(0))
                        chooser
                    }
                    block(intents.constructed(), constructors)
                }
            }
        }
    }

    @Test fun directSendUsesReadOnlyStreamAndClipAndNeverStartsChooser() = withIntents { intents, args ->
        assertTrue(ImageShareSender.shareImage(context, uri, mime, target))
        assertEquals(Intent.ACTION_SEND, args[0])
        val send = intents[0]
        verify(send).type = mime
        verify(send).putExtra(Intent.EXTRA_STREAM, uri)
        verify(send).clipData = clip
        verify(send).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertEquals(Intent.ACTION_SEND, args[1])
        verify(intents[1]).type = mime
        verify(intents[1]).setPackage(target)
        assertSame(send, args[2])
        val direct = intents[2]
        verify(direct).setPackage(target)
        verify(direct).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        verify(context).startActivity(direct)
        verify(context, never()).startActivity(chooser)
    }

    @Test fun failedDirectSendFallsBackToUnrestrictedChooser() = withIntents { intents, _ ->
        doThrow(ActivityNotFoundException()).doNothing().whenever(context).startActivity(any())
        assertTrue(ImageShareSender.shareImage(context, uri, mime, target))
        verify(intents.first(), never()).setPackage(anyOrNull())
        verify(chooser).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        inOrder(context) {
            verify(context).startActivity(intents.last())
            verify(context).startActivity(chooser)
        }
    }

    @Test fun noHandlerUsesChooserAndReportsDenial() = withIntents { _, _ ->
        whenever(pm.queryIntentActivities(any(), eq(PackageManager.MATCH_DEFAULT_ONLY))).thenReturn(emptyList())
        doThrow(SecurityException()).whenever(context).startActivity(any())
        assertFalse(ImageShareSender.shareImage(context, uri, mime, target))
        verify(context).startActivity(chooser)
    }

    @Test fun cancellationDoesNotOpenAnotherActivity() = withIntents { _, _ ->
        doThrow(CancellationException()).whenever(context).startActivity(any())
        assertThrows(CancellationException::class.java) {
            ImageShareSender.shareImage(context, uri, mime, target)
        }
        verify(context, never()).startActivity(chooser)
    }
}
