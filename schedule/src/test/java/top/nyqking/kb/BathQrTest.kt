package top.nyqking.kb

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import top.nyqking.wallet.BathReference

/** Decode a generated, in-memory matrix, never a photograph or real device identifier. */
class BathQrTest {
    @Test fun displayCodeRoundTripPreservesPaddingAndZeroesAndNeverBecomesAShare() {
        val synthetic = "0000042"
        val payload = "  http://zhuli.whxinna.com/#$synthetic"
        val size = 256
        val code = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size)
        repeat(4) {
            val pixels = IntArray(size * size) { index ->
                if (code[index % size, index / size]) 0xff000000.toInt() else 0xffffffff.toInt()
            }
            val frame = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, pixels)))
            val decoded = QRCodeReader().decode(frame).text
            assertEquals(payload, decoded)
            assertEquals(synthetic, BathReference.display(decoded)?.value)
            assertNull(ShareCodec.payloadFromText(decoded))
            code.rotate90()
        }
    }
}
