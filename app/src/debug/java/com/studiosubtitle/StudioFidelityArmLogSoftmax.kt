package com.studiosubtitle

/**
 * Pinned PyTorch 2.11.0 CPU last-dimension log-softmax for contiguous FP32 Whisper
 * rows on its non-SVE AdvSIMD wheel. This deliberately emulates *four* lanes,
 * independent of the JVM's host ISA. PyTorch: LogSoftmaxKernelImpl.h,
 * functional_base.h, vec128_float_neon.h. Not an arbitrary-ISA softmax.
 *
 * SLEEF expf_u10/logf_u10 AdvSIMD scalar-per-lane translation, limited to
 * exp(x<=0) and log(1..vocabulary). Copyright Naoki Shibata and contributors
 * 2010-2024; ARM Ltd. 2010-2024. See notices/FIDELITY-SCORE-SLEEF-LICENSE.txt.
 */
internal object StudioFidelityArmLogSoftmax {
    // Android 28–32 does not expose Math.fma(float). A Float product is exact in
    // Double, but blindly narrowing the Double sum can double-round at a Float
    // midpoint. Resolve just that case using the exact binary64 TwoSum residual.
    internal fun fma(x:Float,y:Float,z:Float):Float {
        val product=x.toDouble()*y.toDouble();val addend=z.toDouble()
        val sum=product+addend;val rounded=sum.toFloat()
        if(kotlin.math.abs(sum)>=java.lang.Float.MIN_NORMAL.toDouble() &&
            (sum.toRawBits() and 0x1fffffffL)!=0x10000000L)return rounded
        if(sum==rounded.toDouble()||!rounded.isFinite())return rounded
        val other=Math.nextAfter(rounded,sum)
        if(sum-rounded.toDouble()!=(other.toDouble()-rounded.toDouble())*0.5)return rounded
        val b=sum-product
        val residual=(product-(sum-b))+(addend-b)
        return if((sum>rounded.toDouble() && residual>0.0)||(sum<rounded.toDouble() && residual<0.0))other else rounded
    }
    private fun pow2(exponent:Int)=Float.fromBits((exponent+127) shl 23)

    private fun expNonpositive(x:Float):Float {
        // Includes masked -Inf and subtraction overflow from two valid finite inputs.
        if(x < -104f)return 0f
        val q=Math.rint((x*1.4426950408889634f).toDouble()).toInt()
        val fq=q.toFloat()
        var r=fma(fq,-0.693145751953125f,x)
        r=fma(fq,-1.428606765330187045e-06f,r)
        var u=0.00019852761761285365f
        u=fma(u,r,0.0013930435525253415f)
        u=fma(u,r,0.008333360776305199f)
        u=fma(u,r,0.041666485369205475f)
        u=fma(u,r,0.1666666716337204f)
        u=fma(u,r,0.5f)
        u=1f+fma(r*r,u,r)
        val half=q shr 1
        return (u*pow2(half))*pow2(q-half)
    }

    private data class DF(val hi:Float,val lo:Float)
    private fun twoSum(a:Float,b:Float):DF {
        val s=a+b;val v=s-a
        return DF(s,(a-(s-v))+(b-v))
    }
    private fun logPositive(d:Float):Float {
        require(d>=1f&&d.isFinite())
        val e=(((d*(1f/0.75f)).toRawBits() ushr 23) and 255)-127
        val m=Float.fromBits(d.toRawBits()-(e shl 23))
        val hi=0.69314718246459960938f*e
        val lo=fma(-1.904654323148236017e-09f,e.toFloat(),fma(0.69314718246459960938f,e.toFloat(),-hi))
        val numerator=twoSum(-1f,m);val denominator=twoSum(1f,m)
        val inv=1f/denominator.hi;val x=numerator.hi*inv
        val u=fma(inv,numerator.hi,-x)
        val v=fma(-denominator.lo,inv,fma(-denominator.hi,inv,1f))
        val xl=fma(x,v,fma(numerator.lo,inv,u))
        val x2=x*x;val t=fma(fma(0.3027294874f,x2,0.3996108174f),x2,0.6666694880f)
        val s=hi+2f*x;val sl=(((hi-s)+2f*x)+lo)+2f*xl
        val tail=(x2*x)*t;val out=s+tail
        return out+(((s-out)+tail)+sl)
    }

    fun logSum(row:FloatArray,max:Float):Float {
        require(row.size>=4 && max.isFinite())
        val lane=FloatArray(4)
        // ATen's masked tail updates only the actual lanes, not zero-padded logits.
        for(i in row.indices)lane[i and 3]+=expNonpositive(row[i]-max)
        // The ATen log_softmax reduction passes a lambda (NOT std::plus);
        // vextq(reorder by 2) then vrev64q(reorder by 1), not vaddvq.
        return logPositive((lane[0]+lane[2])+(lane[1]+lane[3]))
    }
}
