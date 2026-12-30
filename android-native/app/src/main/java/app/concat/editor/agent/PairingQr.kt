// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * The pairing QR shown in Settings: it only tells a client where to ask
 * for pairing (`jambocut://pair?v=1&endpoint=http://<address>:8765`).
 * It carries no token and grants nothing by itself — the client still
 * POSTs /pair and the user approves (or denies) on the phone.
 */
object PairingQr {
    /** Pairing payload for an MCP endpoint like `http://<address>:8765/mcp`. */
    fun payload(mcpEndpoint: String): String {
        val base = mcpEndpoint.removeSuffix("/mcp")
        return "jambocut://pair?v=1&endpoint=" + Uri.encode(base)
    }

    /** Black-on-white QR bitmap, or null if the payload cannot be encoded. */
    fun bitmap(payload: String, sizePx: Int = 512): Bitmap? = try {
        val matrix = MultiFormatWriter().encode(
            payload,
            BarcodeFormat.QR_CODE,
            sizePx,
            sizePx,
            mapOf(
                EncodeHintType.MARGIN to 1,
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            ),
        )
        val pixels = IntArray(matrix.width * matrix.height) { i ->
            if (matrix[i % matrix.width, i / matrix.width]) Color.BLACK else Color.WHITE
        }
        Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    } catch (_: Exception) {
        null
    }
}
