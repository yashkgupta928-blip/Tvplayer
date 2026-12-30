package app.tvplayer

import android.content.SharedPreferences
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import java.util.Properties

object Smb {
    private val base by lazy {
        BaseContext(PropertyConfiguration(Properties().apply {
            setProperty("jcifs.smb.client.minVersion", "SMB202")
            setProperty("jcifs.smb.client.maxVersion", "SMB311")
        }))
    }

    fun context(p: SharedPreferences): CIFSContext {
        val user = p.getString("user", "") ?: ""
        return if (user.isBlank()) base.withGuestCrendentials()
        else base.withCredentials(NtlmPasswordAuthenticator("", user, p.getString("pass", "") ?: ""))
    }

    fun scan(dir: SmbFile, depth: Int, add: (SmbFile) -> Unit) {
        for (f in dir.listFiles()) {
            if (f.isDirectory) { if (depth < 5) runCatching { scan(f, depth + 1, add) } }
            else if (f.name.substringAfterLast('.').lowercase() in setOf("mkv", "mp4", "avi", "mov", "ts", "m4v", "webm")) add(f)
        }
    }
}

class SmbSource(private val context: CIFSContext) : BaseDataSource(true) {
    private var file: SmbRandomAccessFile? = null
    private var uri: Uri? = null
    private var left = 0L

    override fun open(spec: DataSpec): Long {
        uri = spec.uri
        transferInitializing(spec)
        val f = SmbRandomAccessFile(SmbFile(spec.uri.toString().let(Uri::decode), context), "r")
        file = f
        f.seek(spec.position)
        left = if (spec.length == C.LENGTH_UNSET.toLong()) f.length() - spec.position else spec.length
        transferStarted(spec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val n = file!!.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (n < 0) return C.RESULT_END_OF_INPUT
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri() = uri
    override fun close() {
        file?.close()
        file = null
    }
}
