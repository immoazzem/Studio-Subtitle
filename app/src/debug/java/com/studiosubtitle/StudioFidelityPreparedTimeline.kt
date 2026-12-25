package com.studiosubtitle

/** Diagnostic bridge into the already bounded semantic-scene/FireRed planner, not an app preset. */
internal object StudioFidelityPreparedTimeline {
    data class Diagnostic<R>(val scene:Int,val start:Double,val end:Double,val raw:R)
    data class Output<R>(val raw:List<Diagnostic<R>>,val scenes:List<StudioFidelityGroupTimeline.Scene>,
                         val cues:List<StudioFidelityGroupTimeline.Cue>,val logprobRejected:Int,val nonverbalRejected:Int) {
        val exportEnabled get()=false
    }
    fun <R:Any> collect(prepared:StudioClassicFidelityPlan.Prepared,checkCancelled:()->Unit={},
                        decode:(FloatArray)->R?,rows:(R)->List<StudioFidelityGroupTimeline.Raw>):Output<R> {
        val profile=StudioClassicFidelityPlan.profile(prepared.sensitivity)
        val gate=StudioFidelityGroupTimeline.Gate(profile.postModelFilter,profile.logprobThreshold,
            profile.logprobMargin,profile.dropNonverbal)
        val raw=mutableListOf<Diagnostic<R>>();var lp=0;var nv=0
        val scenes=prepared.scenes.mapIndexed { index,scene->
            val kept=mutableListOf<StudioFidelityGroupTimeline.Raw>()
            for(group in scene.vad.groups) {
                checkCancelled()
                val result=decode(prepared.materialize(index,group,checkCancelled)) ?: continue
                raw+=Diagnostic(index,group.asrOffsetSeconds,group.asrEndSeconds,result)
                val out=StudioFidelityGroupTimeline.process(rows(result),group.asrOffsetSeconds,gate)
                kept+=out.rows;lp+=out.logprob;nv+=out.nonverbal
            }
            StudioFidelityGroupTimeline.Scene(scene.slice.asrOffsetSeconds,kept)
        }
        checkCancelled()
        return Output(raw,scenes,StudioFidelityGroupTimeline.stitch(scenes),lp,nv)
    }
}
