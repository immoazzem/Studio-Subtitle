package com.studiosubtitle

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import java.io.File
import java.util.UUID

/** Android instrumentation only. Read raw observations; no arithmetic admission, file write,
 * row update, network call, generation recovery, cleanup, or hidden provider column. */
internal class AndroidRowSpaceProbe(private val ctx: Context, private val dir: File) {
    private val dm = ctx.getSystemService(DownloadManager::class.java)
    private val prefs = ctx.getSharedPreferences("studio_model_downloads_v1", Context.MODE_PRIVATE)

    data class Row(val id: Long, val status: Int, val reason: Int, val total: Long?, val count: Long?,
                   val url: String?, val description: String?, val localUri: String?)
    fun rows(): List<Row> = checkNotNull(dm.query(DownloadManager.Query())).use { c ->
        val names = listOf(DownloadManager.COLUMN_ID, DownloadManager.COLUMN_STATUS, DownloadManager.COLUMN_REASON,
            DownloadManager.COLUMN_TOTAL_SIZE_BYTES, DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR,
            DownloadManager.COLUMN_URI, DownloadManager.COLUMN_DESCRIPTION, DownloadManager.COLUMN_LOCAL_URI)
        val ix = names.map(c::getColumnIndexOrThrow)
        fun number(i: Int) = if (c.isNull(ix[i])) null else c.getLong(ix[i])
        buildList {
            while (c.moveToNext()) add(Row(c.getLong(ix[0]), c.getInt(ix[1]), c.getInt(ix[2]),
                number(3), number(4), c.getString(ix[5]), c.getString(ix[6]), c.getString(ix[7])))
        }
    }

    data class Inode(val status: String, val dev: Long? = null, val ino: Long? = null, val bytes: Long? = null,
                     val blocks512: Long? = null, val blockHint: Long? = null, val links: Long? = null) {
        val allocated: Long? get() = blocks512?.takeIf { it in 0L..(Long.MAX_VALUE / 512L) }?.times(512L)
        fun sameObject(b: Inode) = status == "REG" && b.status == "REG" && dev != null && ino != null &&
            ino != 0L && dev == b.dev && ino == b.ino
    }
    private fun inode(read: () -> StructStat): Inode = try {
        val s = read()
        Inode(if (OsConstants.S_ISREG(s.st_mode)) "REG" else if (OsConstants.S_ISDIR(s.st_mode)) "DIR" else "OTHER",
            s.st_dev, s.st_ino, s.st_size, s.st_blocks, s.st_blksize, s.st_nlink)
    } catch (e: ErrnoException) { Inode(if (e.errno == OsConstants.ENOENT) "ENOENT" else "ERRNO_"+e.errno) }
      catch (e: Exception) { Inode(e.javaClass.simpleName) }

    fun local(file: File): Inode = inode { Os.lstat(file.path) }
    private fun openLocal(file: File): Inode = inode {
        val fd = Os.open(file.path, OsConstants.O_RDONLY or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW, 0)
        try { Os.fstat(fd) } finally { Os.close(fd) }
    }
    private fun openProvider(id: Long): Inode = inode { dm.openDownloadedFile(id).use { Os.fstat(it.fileDescriptor) } }

    data class Volume(val directoryDev: Long?, val blockSize: Long, val availableBlocks: Long, val available: Long,
                      val total: Long, val uuidForPath: String, val storageVolume: String)
    fun volume(root: File = dir): Volume {
        val fs = StatFs(root.path)
        val sm = ctx.getSystemService(StorageManager::class.java)
        val uuid = runCatching { sm.getUuidForPath(root).toString() }.getOrElse { it.javaClass.simpleName }
        val sv = runCatching { sm.getStorageVolume(root)?.let {
            "primary="+it.isPrimary+",emulated="+it.isEmulated+",uuid="+it.uuid+",state="+it.state
        } ?: "not-exposed" }.getOrElse { it.javaClass.simpleName }
        return Volume(local(root).dev, fs.blockSizeLong, fs.availableBlocksLong, fs.availableBytes, fs.totalBytes, uuid, sv)
    }
    data class Journal(val id: Long?, val token: String?, val source: String?, val repair: Boolean)
    data class Sample(val m: StudioModels.Model, val journal: Journal, val row: Row?, val expected: File?,
                      val join: String, val sameSource: Int, val generationMatches: Int, val ownedIds: Set<Long>,
                      val path: Inode, val localFd: Inode, val providerFd: Inode, val volume: Volume) {
        /** A terminal aligned view is NOT a published model or shared-admission permission. Even
         * an aligned active row cannot establish dense written extents, bounded retries or a lock. */
        fun finding(): String {
            if (join != "UUID" && join != "FIXED") return "HOLD_"+join
            val r = row ?: return "HOLD_NO_PROVIDER_ROW"
            if (r.total == null || r.total != m.bytes) return "HOLD_UNKNOWN_OR_DIFFERENT_TOTAL"
            if (r.count == null || r.count !in 0L..m.bytes) return "HOLD_INVALID_RAW_COUNT"
            if (path.status != "REG" || !path.sameObject(localFd)) return "HOLD_PATH_OR_LOCAL_IDENTITY"
            if (volume.directoryDev == null || path.dev != volume.directoryDev) return "HOLD_VOLUME"
            if (path.bytes != r.count || localFd.bytes != r.count) return "HOLD_LOGICAL_SIZE_VS_PROGRESS"
            if (!path.sameObject(providerFd)) return "HOLD_PROVIDER_FD_IDENTITY_OR_ACCESS"
            if (providerFd.bytes != r.count || path.blocks512 != localFd.blocks512 ||
                path.blocks512 != providerFd.blocks512 || path.allocated == null) return "HOLD_ALLOCATION_VIEWS"
            return if (r.status == DownloadManager.STATUS_SUCCESSFUL && r.count == r.total)
                "TERMINAL_VIEWS_AGREE" else "HOLD_ACTIVE_OR_OTHER_UNPROVEN"
        }
        fun evidence() = listOf(journal, row, path, localFd, providerFd, volume.directoryDev, volume.blockSize,
            volume.uuidForPath, volume.storageVolume, join, ownedIds)
        fun report(label: String): String {
            val r = row
            return "SPACE "+label+" model="+m.name+" journalId="+journal.id+" uuid="+(journal.token!=null)+
                " source="+(journal.source==m.url)+" repair="+journal.repair+" join="+join+" sameURL="+sameSource+
                " genRows="+generationMatches+" uidRows="+ownedIds+" row(id,status,reason,total,done)="+
                listOf(r?.id,r?.status,r?.reason,r?.total,r?.count)+" expectedUri="+
                (expected != null && r?.localUri == Uri.fromFile(expected).toString())+
                " lstat="+path+" pathfd="+localFd+" rowfd="+providerFd+" allocated[B]="+
                listOf(path.allocated,localFd.allocated,providerFd.allocated)+" "+volume+" finding="+finding()
        }
    }

    fun sample(m: StudioModels.Model, p: Map<String, *> = prefs.all): Sample {
        val j = Journal(p[m.name] as? Long, p["stage:"+m.name] as? String, p["request-source:"+m.name] as? String,
            p.containsKey("replace:"+m.name))
        val all = rows()    // public query, restricted by Android to this caller's rows
        val tokenOk = j.token != null && runCatching { UUID.fromString(j.token).toString() == j.token }.getOrDefault(false)
        val fixed = j.id != null && j.id > 0L && j.token == null && j.source == null
        val expected = if (tokenOk) File(dir,m.name+"."+j.token+".part") else if (fixed) File(dir,m.name+".part") else null
        val desc = "Download continues if you leave the app. Ref: "+j.token
        val candidates = if (tokenOk) all.filter { it.description == desc } else emptyList()
        // PREPARING is only an observation: never adopt even the sole matching candidate here.
        val r = if (j.id == -2L) candidates.singleOrNull()
                else all.singleOrNull { j.id != null && it.id == j.id }
        val exactDest = expected != null && r?.localUri?.let { it.isNotEmpty() && Uri.parse(it) == Uri.fromFile(expected) } == true
        val join = when {
            j.id == -2L && j.source == m.url && tokenOk && candidates.isEmpty() -> "PREPARING_NO_EXACT_ROW"
            j.id == -2L -> "PREPARING_NOT_SETTLED"
            j.id == null || j.id <= 0L || r == null -> "NO_POSITIVE_JOURNALED_ROW"
            r.url != m.url || !exactDest -> "SOURCE_OR_DESTINATION_UNPROVEN"
            fixed -> "FIXED"
            tokenOk && j.source == m.url && candidates.singleOrNull()?.id == r.id -> "UUID"
            else -> "GENERATION_OR_JOURNAL_UNPROVEN"
        }
        val skip = Inode("not-opened")
        val path = expected?.let(::local) ?: skip
        val localFd = if (expected != null && path.status == "REG") openLocal(expected) else skip
        val providerFd = if (r != null && (join == "UUID" || join == "FIXED")) openProvider(r.id) else skip
        return Sample(m,j,r,expected,join,all.count { it.url == m.url },candidates.size,all.map { it.id }.toSet(),
            path, localFd, providerFd, volume())
    }
}
