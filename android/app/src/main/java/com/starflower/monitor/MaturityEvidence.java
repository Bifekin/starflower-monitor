package com.starflower.monitor;

import java.util.*;

/** A weak partial detection does not veto a clear full label; credible conflicts still block picking. */
public final class MaturityEvidence {
    private MaturityEvidence(){}
    public static PpOcr.Text resolve(List<PpOcr.Text> candidates){
        if(candidates.isEmpty())throw new IllegalArgumentException("卡片成熟度未读清，稍后重试");
        PpOcr.Text best=candidates.get(0);for(PpOcr.Text c:candidates)if(c.confidence>best.confidence)best=c;
        double expected=Rules.maturity(best.text);
        for(PpOcr.Text c:candidates){
            if(Rules.maturity(c.text)==expected)continue;
            if(best.confidence>=.95&&c.confidence<.85)continue;
            throw new IllegalArgumentException("成熟度识别冲突："+best.text+"（"+Math.round(best.confidence*100)+"%）与"+c.text+"（"+Math.round(c.confidence*100)+"%），稍后重试");
        }
        return best;
    }
}
