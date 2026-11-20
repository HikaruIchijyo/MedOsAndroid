package com.medos.mobile.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * A tiny, dependency-free glTF 2.0 (GLB) reader for the anatomy atlas. It extracts triangle
 * geometry, node transforms and base colours from the binary container so the model can be drawn
 * with Compose Canvas on phone and desktop alike. It is deliberately not a full PBR renderer: the
 * aim is to see the installed model in the app, offline, without a WebView or a native 3D library.
 */
data class GlbTriangle(val p: FloatArray, val color: Long)
data class GlbScene(val triangles: List<GlbTriangle>, val center: FloatArray, val radius: Float)

private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
private fun JsonElement?.arr(): List<JsonElement>? = (this as? JsonArray)?.toList()
private fun JsonElement?.asInt(def: Int = 0): Int = (this as? JsonPrimitive)?.content?.toIntOrNull() ?: def
private fun JsonElement?.asFloat(def: Float = 0f): Float = (this as? JsonPrimitive)?.content?.toFloatOrNull() ?: def
private fun JsonElement?.asString(): String? = (this as? JsonPrimitive)?.content

/** Keyed access on a JSON object, with a default when the key is missing or not a number. */
private fun JsonObject?.int(name: String, def: Int = 0): Int = this?.get(name).asInt(def)
private fun JsonObject?.flt(name: String, def: Float = 0f): Float = this?.get(name).asFloat(def)
private fun JsonObject?.str(name: String): String? = this?.get(name).asString()

private fun i32(b: ByteArray, o: Int): Int =
    (b[o].toInt() and 0xFF) or
        ((b[o + 1].toInt() and 0xFF) shl 8) or
        ((b[o + 2].toInt() and 0xFF) shl 16) or
        ((b[o + 3].toInt() and 0xFF) shl 24)

private fun f32(b: ByteArray, o: Int): Float = Float.fromBits(i32(b, o))

private fun identity() = floatArrayOf(
    1f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f,
    0f, 0f, 1f, 0f,
    0f, 0f, 0f, 1f,
)

/** Column-major a·b, matching glTF matrices. */
private fun mul(a: FloatArray, b: FloatArray): FloatArray {
    val out = FloatArray(16)
    for (c in 0..3) for (r in 0..3) {
        var s = 0f
        for (k in 0..3) s += a[k * 4 + r] * b[c * 4 + k]
        out[c * 4 + r] = s
    }
    return out
}

private fun nodeMatrix(n: JsonObject): FloatArray {
    n["matrix"]?.arr()?.let { m ->
        if (m.size == 16) return FloatArray(16) { i -> m[i].asFloat() }
    }
    val t = n["translation"]?.arr()
    val r = n["rotation"]?.arr() // quaternion x,y,z,w
    val s = n["scale"]?.arr()
    val x = r?.getOrNull(0).asFloat(); val y = r?.getOrNull(1).asFloat()
    val z = r?.getOrNull(2).asFloat(); val w = if (r != null && r.size == 4) r[3].asFloat() else 1f
    val x2 = x + x; val y2 = y + y; val z2 = z + z
    val xx = x * x2; val xy = x * y2; val xz = x * z2
    val yy = y * y2; val yz = y * z2; val zz = z * z2
    val wx = w * x2; val wy = w * y2; val wz = w * z2
    val m = identity()
    m[0] = 1f - (yy + zz); m[1] = xy + wz; m[2] = xz - wy
    m[4] = xy - wz; m[5] = 1f - (xx + zz); m[6] = yz + wx
    m[8] = xz + wy; m[9] = yz - wx; m[10] = 1f - (xx + yy)
    val sx = s?.getOrNull(0).asFloat(1f); val sy = s?.getOrNull(1).asFloat(1f); val sz = s?.getOrNull(2).asFloat(1f)
    for (i in intArrayOf(0, 1, 2)) {
        m[i] *= sx; m[4 + i] *= sy; m[8 + i] *= sz
    }
    m[12] = t?.getOrNull(0).asFloat(); m[13] = t?.getOrNull(1).asFloat(); m[14] = t?.getOrNull(2).asFloat()
    return m
}

private fun transform(m: FloatArray, x: Float, y: Float, z: Float, out: FloatArray, at: Int) {
    out[at] = m[0] * x + m[4] * y + m[8] * z + m[12]
    out[at + 1] = m[1] * x + m[5] * y + m[9] * z + m[13]
    out[at + 2] = m[2] * x + m[6] * y + m[10] * z + m[14]
}

/** Read one accessor as float vectors. Only FLOAT component type is supported (positions). */
private fun floats(
    accessors: List<JsonElement>, views: List<JsonElement>, bin: ByteArray?,
    index: Int, components: Int,
): FloatArray? {
    if (index < 0) return null
    val acc = accessors.getOrNull(index)?.obj() ?: return null
    if (acc.int("componentType", -1) != 5126) return null
    val comps = when (acc.str("type")) {
        "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4
        else -> return null
    }
    if (comps != components || bin == null) return null
    val view = views.getOrNull(acc.int("bufferView", -1))?.obj() ?: return null
    val count = acc.int("count")
    if (count <= 0) return null
    val base = view.int("byteOffset") + acc.int("byteOffset")
    val stride = view.int("byteStride").takeIf { it > 0 } ?: (4 * comps)
    val out = FloatArray(count * comps)
    for (j in 0 until count) for (k in 0 until comps) {
        val at = base + j * stride + k * 4
        if (at + 4 > bin.size) return null
        out[j * comps + k] = f32(bin, at)
    }
    return out
}

/** Read one SCALAR accessor as indices (unsigned byte/short/int). */
private fun indices(accessors: List<JsonElement>, views: List<JsonElement>, bin: ByteArray?, index: Int): IntArray? {
    if (index < 0) return null
    val acc = accessors.getOrNull(index)?.obj() ?: return null
    if (acc.str("type") != "SCALAR" || bin == null) return null
    val view = views.getOrNull(acc.int("bufferView", -1))?.obj() ?: return null
    val count = acc.int("count")
    if (count <= 0) return null
    val base = view.int("byteOffset") + acc.int("byteOffset")
    val stride = view.int("byteStride").takeIf { it > 0 } ?: when (acc.int("componentType")) {
        5121 -> 1; 5123 -> 2; 5125 -> 4; else -> return null
    }
    val out = IntArray(count)
    for (j in 0 until count) {
        val at = base + j * stride
        out[j] = when (acc.int("componentType")) {
            5121 -> if (at < bin.size) bin[at].toInt() and 0xFF else return null
            5123 -> if (at + 2 <= bin.size) (i32(bin, at) and 0xFFFF) else return null
            5125 -> if (at + 4 <= bin.size) i32(bin, at) else return null
            else -> return null
        }
    }
    return out
}

/** Parse a GLB byte array into a capped triangle soup ready for Canvas drawing. */
fun parseGlb(bytes: ByteArray, maxTriangles: Int = 12000): GlbScene? = runCatching {
    require(bytes.size >= 20) { "GLB too small" }
    require(i32(bytes, 0) == 0x46546C67) { "not a GLB" } // 'glTF'
    require(i32(bytes, 4) == 2) { "unsupported glTF version" }
    var json: JsonObject? = null
    var bin: ByteArray? = null
    var off = 12
    while (off + 8 <= bytes.size) {
        val len = i32(bytes, off)
        val type = i32(bytes, off + 4)
        if (len <= 0 || off + 8 + len > bytes.size) break
        val chunk = bytes.copyOfRange(off + 8, off + 8 + len)
        when (type) {
            0x4E4F534A -> json = Json.parseToJsonElement(chunk.decodeToString()).obj() // JSON
            0x004E4942 -> bin = chunk // BIN\0
        }
        off += 8 + len
    }
    val root = json ?: return@runCatching null
    val accessors = root["accessors"]?.arr().orEmpty()
    val views = root["bufferViews"]?.arr().orEmpty()
    val meshes = root["meshes"]?.arr().orEmpty()
    val nodes = root["nodes"]?.arr().orEmpty()
    val materials = root["materials"]?.arr().orEmpty()

    fun primitiveColor(p: JsonObject): Long {
        val matIndex = p.int("material", -1)
        val factor = materials.getOrNull(matIndex)?.obj()?.get("pbrMetallicRoughness")?.obj()
            ?.get("baseColorFactor")?.arr()
        if (factor == null || factor.size < 3) return 0xFFD9B382L
        val r = (factor[0].asFloat() * 255).toInt().coerceIn(0, 255)
        val g = (factor[1].asFloat() * 255).toInt().coerceIn(0, 255)
        val b = (factor[2].asFloat() * 255).toInt().coerceIn(0, 255)
        return (0xFFL shl 24) or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
    }

    // Pass 1: count triangles so the stride can cap very dense models before we allocate.
    var total = 0
    meshes.forEach { mesh ->
        mesh.obj()?.get("primitives")?.arr()?.forEach { prim ->
            val p = prim.obj() ?: return@forEach
            val ic = p.int("indices", -1)
            val positionIndex = p["attributes"]?.obj()?.int("POSITION", -1) ?: -1
            val count = if (ic >= 0) accessors.getOrNull(ic)?.obj()?.int("count") ?: 0
            else accessors.getOrNull(positionIndex)?.obj()?.int("count") ?: 0
            total += count / 3
        }
    }
    if (total <= 0) return@runCatching null
    val stride = max(1, ceil(total.toDouble() / maxTriangles).toInt())

    val triangles = ArrayList<GlbTriangle>(min(total, maxTriangles))
    var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE

    fun addMesh(meshIndex: Int, world: FloatArray) {
        val mesh = meshes.getOrNull(meshIndex)?.obj() ?: return
        mesh["primitives"]?.arr()?.forEach { prim ->
            val p = prim.obj() ?: return@forEach
            val posIndex = p["attributes"]?.obj()?.int("POSITION", -1) ?: -1
            val pos = floats(accessors, views, bin, posIndex, 3) ?: return@forEach
            val ic = p.int("indices", -1)
            var idx: IntArray? = if (ic >= 0) indices(accessors, views, bin, ic) else null
            if (idx == null) idx = IntArray(pos.size / 3) { it }
            val color = primitiveColor(p)
            var t = 0
            var tri = 0
            while (t + 2 < idx.size) {
                if (tri % stride == 0 && triangles.size < maxTriangles) {
                    val a = idx[t]; val b = idx[t + 1]; val c = idx[t + 2]
                    if (a in 0 until pos.size / 3 && b in 0 until pos.size / 3 && c in 0 until pos.size / 3) {
                        val out = FloatArray(9)
                        transform(world, pos[a * 3], pos[a * 3 + 1], pos[a * 3 + 2], out, 0)
                        transform(world, pos[b * 3], pos[b * 3 + 1], pos[b * 3 + 2], out, 3)
                        transform(world, pos[c * 3], pos[c * 3 + 1], pos[c * 3 + 2], out, 6)
                        for (k in 0..2) {
                            val x = out[k * 3]; val y = out[k * 3 + 1]; val z = out[k * 3 + 2]
                            if (x < minX) minX = x; if (x > maxX) maxX = x
                            if (y < minY) minY = y; if (y > maxY) maxY = y
                            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
                        }
                        triangles += GlbTriangle(out, color)
                    }
                }
                t += 3; tri++
            }
        }
    }

    val roots = root["scenes"]?.arr()?.firstOrNull()?.obj()?.get("nodes")?.arr()
    if (roots != null && roots.isNotEmpty()) {
        fun visit(index: Int, parent: FloatArray, depth: Int) {
            if (depth > 64) return
            val node = nodes.getOrNull(index)?.obj() ?: return
            val world = mul(parent, nodeMatrix(node))
            val mi = node.int("mesh", -1)
            if (mi >= 0) addMesh(mi, world)
            node["children"]?.arr()?.forEach { visit(it.asInt(), world, depth + 1) }
        }
        roots.forEach { visit(it.asInt(), identity(), 0) }
    } else {
        meshes.indices.forEach { addMesh(it, identity()) }
    }
    if (triangles.isEmpty()) return@runCatching null

    val center = floatArrayOf((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2)
    val radius = max(0.001f, maxOf(maxX - minX, maxY - minY, maxZ - minZ) / 2)
    GlbScene(triangles, center, radius)
}.getOrNull()
