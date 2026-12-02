package com.starflower.monitor;

import java.util.concurrent.CancellationException;

/** A fresh read transaction may retry; a dispatched harvest must never be repeated here. */
public final class ReadRetry {
    public static final int MAX_ATTEMPTS=3;
    public interface Attempt<T>{T read(int attempt)throws Exception;}
    public interface Observer{void retry(int failedAttempt,Exception failure);}
    public static final class Exhausted extends Exception {
        Exhausted(Exception cause){super("本轮已尝试3次仍未读清，保留果实，按原间隔下轮重测："+cause.getMessage(),cause);}
    }
    public static final class Dispatched extends Exception {
        public Dispatched(Exception cause){super(cause.getMessage(),cause);}
    }
    private ReadRetry(){}
    public static <T>T run(Attempt<T> operation,Observer observer)throws Exception{
        for(int attempt=1;attempt<=MAX_ATTEMPTS;attempt++){
            try{return operation.read(attempt);}
            catch(CancellationException|InterruptedException|Dispatched stop){throw stop;}
            catch(Exception failure){
                if(ManagementWatch.unavailable(failure))throw failure;
                if(attempt==MAX_ATTEMPTS)throw new Exhausted(failure);
                observer.retry(attempt,failure);
            }
        }
        throw new AssertionError("unreachable");
    }
}
