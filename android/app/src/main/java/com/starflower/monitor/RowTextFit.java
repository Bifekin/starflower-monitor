package com.starflower.monitor;

/** Preserve the preferred size unless the actual styled row exceeds its usable width. */
public final class RowTextFit {
    private RowTextFit(){}
    public static float choose(float available,java.util.function.DoubleUnaryOperator measure){
        if(available<=0||measure.applyAsDouble(12)<=available)return 12;
        for(float size=11.75f;size>=8;size-=0.25f)if(measure.applyAsDouble(size)<=available)return size;
        return 8;
    }
}
