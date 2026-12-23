package com.studiosubtitle
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException

private fun rejected(work: () -> Unit) {
    try { work(); error("Expected bundle rejection") } catch (_: IllegalArgumentException) { }
}
fun main(args: Array<String>) {
    val tiny = StudioClassicCt2Model.assets.associateBy { it.name }
    val large = StudioClassicBalancedModel.assets.associateBy { it.name }
    check(tiny.keys == large.keys && large.keys == setOf("config.json", "model.bin", "tokenizer.json", "vocabulary.txt"))
    check(StudioClassicCt2Model.directoryName != StudioClassicBalancedModel.directoryName)
    check(StudioClassicBalancedModel.revision == "f0fe81560cb8b68660e564f55dd99207059c092e")
    check(large.getValue("model.bin").bytes == 3_086_912_962L && large.getValue("model.bin").sha256 != tiny.getValue("model.bin").sha256)
    check(large.getValue("config.json").sha256 != tiny.getValue("config.json").sha256)
    for (name in listOf("tokenizer.json", "vocabulary.txt")) check(large.getValue(name).sha256 == tiny.getValue(name).sha256)
    check(large.values.all { it.url == "https://huggingface.co/Systran/faster-whisper-large-v2/resolve/${StudioClassicBalancedModel.revision}/${it.name}" })
    check(tiny.values.all { it.url.startsWith("https://huggingface.co/Systran/faster-whisper-tiny/resolve/") })
    val dir = Files.createTempDirectory("classic-bundle-qa-").toFile()
    try {
        val manifest = listOf(StudioClassicBundleContract.Asset("model.bin", 3L, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"))
        val model = File(dir,"model.bin")
        val extra = File(dir,"unexpected")
        rejected { StudioClassicBundleContract.verify(dir, manifest, "Fixture") }
        model.writeText("abc")
        StudioClassicBundleContract.verify(dir, manifest,"Fixture")
        rejected { StudioClassicCt2Model.verify(dir) }
        rejected { StudioClassicBalancedModel.verify(dir) }
        extra.writeText("x")
        rejected { StudioClassicBundleContract.verify(dir,manifest,"Fixture") }
        check(extra.delete())
        model.writeText("abd")
        rejected { StudioClassicBundleContract.verify(dir,manifest,"Fixture") }
        model.writeText("ab")
        rejected { StudioClassicBundleContract.verify(dir,manifest,"Fixture") }
        model.writeText("abc")
        var checks = 0
        try { StudioClassicBundleContract.verify(dir,manifest,"Fixture") { if (++checks == 3) throw CancellationException("test") }; error("Expected cancellation") } catch (_: CancellationException) { check(checks == 3) }
        StudioClassicBundleContract.verify(dir,manifest,"Fixture")
    } finally { dir.deleteRecursively() }
    if (args.isNotEmpty()) {
        val source = File(args.single())
        val sidecars = Files.createTempDirectory("classic-sidecars-qa-").toFile()
        try {
            val manifest = large.values.filter { it.name != "model.bin" }.map { StudioClassicBundleContract.Asset(it.name,it.bytes,it.sha256) }
            for (asset in manifest) File(source,asset.name).copyTo(File(sidecars,asset.name))
            StudioClassicBundleContract.verify(sidecars,manifest,"Balanced real sidecars")
            rejected { StudioClassicBalancedModel.verify(sidecars) }
            rejected { StudioClassicCt2Model.verify(sidecars) }
            val config=File(sidecars,"config.json")
            val bytes=config.readBytes()
            bytes[0]=(bytes[0].toInt() xor 1).toByte()
            config.writeBytes(bytes)
            rejected { StudioClassicBundleContract.verify(sidecars,manifest,"Balanced real sidecars") }
            println("BALANCED_REAL_SIDECARS_PASS count=3; missing weight rejected; same-size corruption rejected")
        } finally { sidecars.deleteRecursively() }
    }
    println("CLASSIC_BUNDLE_CONTRACT_HOST_PASS")
}
