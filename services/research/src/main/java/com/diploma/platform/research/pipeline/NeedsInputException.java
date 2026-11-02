package com.diploma.platform.research.pipeline;

import com.diploma.platform.research.ResearchResult;

public class NeedsInputException extends RuntimeException {

    private final ResearchResult result;

    public NeedsInputException(ResearchResult result) {
        super("Research needs input");
        this.result = result;
    }

    public ResearchResult result() {
        return result;
    }
}
