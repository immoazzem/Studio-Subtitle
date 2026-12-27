package com.studiosubtitle

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Authority at an acknowledged tracker park. Model names alone never grant Stop authority. */
internal data class StudioParkedDownload(
    val owner: String, val boot: Int, val started: Long, val translation: Boolean,
    val members: List<Member>, val issue: String?, val stop: Boolean
) {
    data class Member(val name: String, val row: Long, val stage: String?, val source: String?, val repair: String?)

    fun encode(): String = JSONObject().apply {
        put("v",1); put("owner",owner); put("boot",boot); put("started",started)
        put("translation",translation); put("stop",stop); put("issue",issue ?: JSONObject.NULL)
        put("members",JSONArray().apply {
            members.forEach { m -> put(JSONObject().apply {
                put("model",m.name); put("row",m.row); put("stage",m.stage ?: JSONObject.NULL)
                put("source",m.source ?: JSONObject.NULL); put("repair",m.repair ?: JSONObject.NULL)
            }) }
        })
    }.toString()

    companion object {
        private fun JSONObject.nullable(k: String): String? =
            if (get(k) === JSONObject.NULL) null else get(k) as String

        private fun JSONObject.integer(k: String): Long = when (val n=get(k)) {
            is Int -> n.toLong(); is Long -> n; else -> throw IllegalArgumentException("Invalid download receipt number")
        }

        fun read(raw: String, catalog: List<StudioModels.Model>): StudioParkedDownload {
            val j = JSONObject(raw)
            require(j.integer("v") == 1L)
            val owner = j.get("owner") as String
            require(UUID.fromString(owner).toString() == owner)
            val known = catalog.associateBy { it.name }; val a = j.getJSONArray("members")
            require(a.length() in 1..known.size)
            val members = (0 until a.length()).map { i ->
                val m=a.getJSONObject(i)
                val name=m.get("model") as String; require(name in known)
                val row=m.integer("row"); val token=m.nullable("stage"); val source=m.nullable("source")
                val repair=m.nullable("repair")
                require(row == -1L || row == -2L || row > 0L)
                require(token == null || UUID.fromString(token).toString() == token)
                require(source == null || token != null && source == known.getValue(name).url)
                require(row != -1L || token == null && source == null && repair == null)
                require(row != -2L || token != null && source != null)
                Member(name,row,token,source,repair)
            }
            require(members.map { it.name }.distinct().size == members.size)
            val started=j.integer("started"); val boot=j.integer("boot")
            require(started >= 0 && boot in -1L..Int.MAX_VALUE.toLong())
            return StudioParkedDownload(owner,boot.toInt(),started,j.get("translation") as Boolean,members,j.nullable("issue"),j.get("stop") as Boolean)
        }
    }
}
