package xyz.flux.tv

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Copie compacte d'une liste déjà décodée. La relire est bien plus rapide que de relire
 * le texte JSON du fournisseur (qui demandait de tout décoder deux fois à chaque ouverture).
 * Elle est liée au fichier source : si celui-ci change, la copie est refaite.
 */
object PlaylistCache {
    private const val VERSION = 2

    private fun DataOutputStream.str(s: String?) {
        if (s == null) { writeInt(-1); return }
        val b = s.toByteArray(Charsets.UTF_8); writeInt(b.size); write(b)
    }
    private fun DataInputStream.str(): String? {
        val n = readInt(); if (n < 0) return null
        if (n > 10_000_000) throw IllegalStateException("taille")
        val b = ByteArray(n); readFully(b); return String(b, Charsets.UTF_8)
    }
    private fun DataInputStream.s(): String = str() ?: ""

    fun save(bin: File, pl: Playlist, source: File, tag: String = "") {
        try {
            val tmp = File(bin.path + ".tmp")
            DataOutputStream(tmp.outputStream().buffered(1 shl 16)).use { o ->
                o.writeInt(VERSION); o.writeLong(source.lastModified()); o.writeLong(source.length()); o.str(tag)
                o.str(pl.epgUrl); o.writeLong(pl.loaded)
                val a = pl.account
                o.writeBoolean(a != null)
                if (a != null) { o.writeInt(a.auth); o.str(a.status); o.writeLong(a.exp ?: Long.MIN_VALUE); o.writeInt(a.maxConn); o.writeInt(a.active) }
                o.writeInt(pl.live.size)
                for (c in pl.live) {
                    o.str(c.id); o.str(c.name); o.str(c.logo); o.str(c.group); o.str(c.url); o.str(c.alt); o.str(c.tvgId)
                    o.writeInt(c.num); o.str(c.catchup); o.writeInt(c.catchupDays); o.str(c.catchupSource); o.writeLong(c.streamId)
                }
                o.writeInt(pl.movies.size)
                for (m in pl.movies) {
                    o.str(m.id); o.str(m.name); o.str(m.logo); o.str(m.group); o.str(m.url)
                    o.writeDouble(m.rating); o.writeLong(m.added); o.writeLong(m.vodId)
                }
                o.writeInt(pl.series.size)
                for (s in pl.series) {
                    o.str(s.id); o.str(s.name); o.str(s.logo); o.str(s.group)
                    o.writeDouble(s.rating); o.str(s.plot); o.writeLong(s.added); o.writeLong(s.seriesId)
                }
            }
            if (!tmp.renameTo(bin)) { bin.delete(); tmp.renameTo(bin) }
        } catch (e: Throwable) { bin.delete() }
    }

    /** null si la copie n'existe pas, est abîmée ou ne correspond plus au fichier source. */
    fun load(bin: File, source: File, tag: String = ""): Playlist? {
        if (!bin.exists() || !source.exists()) return null
        return try {
            DataInputStream(bin.inputStream().buffered(1 shl 16)).use { i ->
                if (i.readInt() != VERSION) return null
                if (i.readLong() != source.lastModified() || i.readLong() != source.length()) return null
                if (i.s() != tag) return null
                val epg = i.s(); val loaded = i.readLong()
                val account = if (i.readBoolean()) {
                    val auth = i.readInt(); val st = i.s(); val exp = i.readLong(); val mx = i.readInt(); val ac = i.readInt()
                    Account(auth, st, if (exp == Long.MIN_VALUE) null else exp, mx, ac)
                } else null
                val nl = i.readInt(); val live = ArrayList<Channel>(nl)
                repeat(nl) {
                    live.add(Channel(i.s(), i.s(), i.s(), i.s(), i.s(), i.str(), i.s(), i.readInt(), i.s(), i.readInt(), i.s(), i.readLong()))
                }
                val nm = i.readInt(); val movies = ArrayList<Movie>(nm)
                repeat(nm) { movies.add(Movie(i.s(), i.s(), i.s(), i.s(), i.s(), i.readDouble(), i.readLong(), i.readLong())) }
                val ns = i.readInt(); val series = ArrayList<Series>(ns)
                repeat(ns) { series.add(Series(i.s(), i.s(), i.s(), i.s(), i.readDouble(), i.s(), i.readLong(), i.readLong())) }
                Playlist(live, movies, series, epg, account, loaded)
            }
        } catch (e: Throwable) { null }
    }
}
