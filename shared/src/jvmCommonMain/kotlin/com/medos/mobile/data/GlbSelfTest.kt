package com.medos.mobile.data

import java.io.File

/**
 * Structural check for the dependency-free GLB reader. Builds a tiny valid glTF 2.0 binary in
 * memory — one red triangle — and verifies the parser extracts its geometry, transform and colour.
 * No model, patient data or pack is committed. A real model can be checked with `--glb-file=<path>`.
 */
object GlbSelfTest {

    private fun ByteArray.i32(off: Int, v: Int) {
        this[off] = (v and 0xFF).toByte()
        this[off + 1] = ((v shr 8) and 0xFF).toByte()
        this[off + 2] = ((v shr 16) and 0xFF).toByte()
        this[off + 3] = ((v shr 24) and 0xFF).toByte()
    }

    /** One triangle, indices as uint16, one red material, one mesh under the default scene. */
    private fun triangleGlb(): ByteArray {
        val json = """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],""" +
            """"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":0},""" +
            """"indices":1,"material":0}]}],"materials":[{"pbrMetallicRoughness":{"baseColorFactor":[1,0,0,1]}}],""" +
            """"accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3","min":[0,0,0],"max":[1,1,0]},""" +
            """{"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}],""" +
            """"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":6}],""" +
            """"buffers":[{"byteLength":42}]}"""
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - jsonBytes.size % 4) % 4
        val jsonChunk = ByteArray(jsonBytes.size + jsonPad) { ' '.code.toByte() }
        jsonBytes.copyInto(jsonChunk)

        val bin = ByteArray(44) // 36 bytes of positions + 6 bytes of indices, padded to 44
        val verts = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
        verts.forEachIndexed { i, f -> bin.i32(i * 4, f.toBits()) }
        listOf(0, 1, 2).forEachIndexed { i, idx ->
            bin[36 + i * 2] = (idx and 0xFF).toByte()
            bin[37 + i * 2] = ((idx shr 8) and 0xFF).toByte()
        }

        val out = ByteArray(12 + 8 + jsonChunk.size + 8 + bin.size)
        out.i32(0, 0x46546C67) // 'glTF'
        out.i32(4, 2)
        out.i32(8, out.size)
        out.i32(12, jsonChunk.size)
        out.i32(16, 0x4E4F534A) // 'JSON'
        jsonChunk.copyInto(out, 20)
        val binStart = 20 + jsonChunk.size
        out.i32(binStart, bin.size)
        out.i32(binStart + 4, 0x004E4942) // 'BIN\0'
        bin.copyInto(out, binStart + 8)
        return out
    }

    fun run(): String {
        val scene = parseGlb(triangleGlb()) ?: error("synthetic GLB did not parse")
        check(scene.triangles.size == 1) { "expected 1 triangle, got ${scene.triangles.size}" }
        val tri = scene.triangles.first()
        check(tri.p.size == 9) { "triangle must carry 3 XYZ vertices" }
        check(tri.color == 0xFFFF0000L) { "red baseColorFactor was not read (got ${tri.color.toString(16)})" }
        check(kotlin.math.abs(scene.center[0] - 0.5f) < 0.001f && kotlin.math.abs(scene.center[1] - 0.5f) < 0.001f) {
            "mesh center should be (0.5, 0.5, 0) — got ${scene.center.contentToString()}"
        }
        check(kotlin.math.abs(scene.radius - 0.5f) < 0.001f) { "radius should be 0.5, got ${scene.radius}" }
        check(parseGlb(ByteArray(8)) == null) { "truncated GLB must be rejected" }
        val badMagic = triangleGlb().also { it[0] = 0 }
        check(parseGlb(badMagic) == null) { "wrong magic must be rejected" }
        return "glb self-test OK · synthetic glTF 2.0 · 1 triangle · colour+center+radius · malformed rejected"
    }

    /** Optional structural check of a real GLB supplied by path; reports only counts, never data. */
    fun runFile(path: String): String {
        val f = File(path)
        check(f.isFile) { "not a file: $path" }
        val scene = parseGlb(f.readBytes()) ?: error("could not parse GLB: ${f.name}")
        check(scene.triangles.isNotEmpty()) { "GLB has no drawable triangles: ${f.name}" }
        return "glb file OK · ${f.name} · ${scene.triangles.size} triangles · radius ${"%.2f".format(scene.radius)}"
    }
}
