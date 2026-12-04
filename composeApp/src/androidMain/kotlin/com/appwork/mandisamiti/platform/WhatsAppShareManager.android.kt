package com.appwork.mandisamiti.platform

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

actual class WhatsAppShareManager(private val context: Context) {

    actual fun shareReceiptImage(
        imageBytes: ByteArray,
        phoneNumber: String?,
        caption: String,
        app: WhatsAppApp?
    ) {
        try {
            val cachePath = File(context.cacheDir, "receipts")
            cachePath.mkdirs()
            val receiptFile = File(cachePath, "mandi_receipt_${System.currentTimeMillis()}.png")
            FileOutputStream(receiptFile).use { it.write(imageBytes) }

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                receiptFile
            )

            val target = app ?: installedApps().firstOrNull()
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_TEXT, caption)
                if (!phoneNumber.isNullOrBlank()) {
                    val digits = phoneNumber.filter { it.isDigit() }.takeLast(10)
                    if (digits.length == 10) {
                        putExtra("jid", "91$digits@s.whatsapp.net")
                    }
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (target != null) {
                    setPackage(target.packageName)
                }
            }

            if (target != null) {
                shareIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(shareIntent)
                    return
                } catch (_: ActivityNotFoundException) {
                    // Fall through to chooser
                }
            }
            startChooser(shareIntent, "पर्ची व्हाट्सएप पर भेजें")
        } catch (e: Exception) {
            shareText(caption, phoneNumber, app)
        }
    }

    private fun findActivity(ctx: Context): Activity? {
        var cur: Context? = ctx
        while (cur is ContextWrapper) {
            if (cur is Activity) return cur
            cur = cur.baseContext
        }
        return null
    }

    actual fun shareReceiptHtml(
        htmlContent: String,
        caption: String,
        phoneNumber: String?,
        app: WhatsAppApp?
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            val activity = findActivity(context)
            val decor = activity?.window?.decorView as? ViewGroup
            if (activity == null || decor == null) {
                shareText(caption, phoneNumber, app)
                return@post
            }
            var handled = false
            val width = 800
            val webView = WebView(activity).apply {
                settings.javaScriptEnabled = false
                setBackgroundColor(Color.WHITE)
                visibility = View.INVISIBLE
                layoutParams = ViewGroup.LayoutParams(width, 1200)
            }
            val cleanup = {
                decor.removeView(webView)
                webView.destroy()
            }
            val fallbackRunnable = Runnable {
                if (!handled) {
                    handled = true
                    cleanup()
                    shareText(caption, phoneNumber, app)
                }
            }
            mainHandler.postDelayed(fallbackRunnable, 2500L)

            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    webView.postDelayed({
                        if (handled) return@postDelayed
                        handled = true
                        mainHandler.removeCallbacks(fallbackRunnable)
                        try {
                            @Suppress("DEPRECATION")
                            val height = (webView.contentHeight * webView.scale).toInt().coerceIn(400, 4000)
                            webView.measure(
                                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
                            )
                            webView.layout(0, 0, width, height)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(bitmap)
                            canvas.drawColor(Color.WHITE)
                            webView.draw(canvas)
                            val baos = ByteArrayOutputStream()
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
                            bitmap.recycle()
                            cleanup()
                            shareReceiptImage(baos.toByteArray(), phoneNumber, caption, app)
                        } catch (_: Exception) {
                            cleanup()
                            shareText(caption, phoneNumber, app)
                        }
                    }, 200L)
                }
            }
            decor.addView(webView)
            webView.loadDataWithBaseURL(null, htmlContent, "text/html", "UTF-8", null)
        }
    }

    actual fun installedApps(): List<WhatsAppApp> = WhatsAppApp.entries.filter { app ->
        runCatching { context.packageManager.getApplicationInfo(app.packageName, 0).enabled }
            .getOrDefault(false)
    }

    actual fun shareText(
        text: String,
        phoneNumber: String?,
        app: WhatsAppApp?
    ) {
        val target = app ?: installedApps().firstOrNull()
        if (target != null) {
            val intent = if (phoneNumber != null) {
                Intent(Intent.ACTION_VIEW, Uri.parse(whatsAppSendUrl(phoneNumber, text)))
            } else {
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
            }
            intent.setPackage(target.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return
            } catch (e: ActivityNotFoundException) {
                // fall through to the system share sheet
            }
        }
        val genericIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startChooser(genericIntent, "पर्ची शेयर करें")
    }

    // createChooser() does not carry NEW_TASK over from the wrapped intent, and this class holds the
    // application context, so the flag must be on the chooser itself or startActivity throws.
    private fun startChooser(target: Intent, title: String) {
        context.startActivity(Intent.createChooser(target, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
