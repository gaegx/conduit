package com.diploma.platform.research.pipeline;

import com.diploma.platform.research.api.StudyRequest;
import com.diploma.platform.research.api.StudyResponse;
import com.diploma.platform.research.ResearchOrchestrator;
import com.diploma.platform.research.ResearchResult;
import com.diploma.platform.research.ResearchStatus;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Sync eval helper. Product Research path uses {@link ResearchOrchestrator} (and later Redis).
 */
@Service
public class StudyService {

    private final ResearchOrchestrator researchOrchestrator;

    public StudyService(ResearchOrchestrator researchOrchestrator) {
        this.researchOrchestrator = researchOrchestrator;
    }

    public StudyResponse study(StudyRequest request) {
        ResearchResult result = researchOrchestrator.run(request);
        if (result.status() == ResearchStatus.SUCCESS) {
            return new StudyResponse(
                    result.apiModel(),
                    result.manifestYaml(),
                    result.warnings(),
                    result.confidence(),
                    result.selectedOperationIds(),
                    result.publish());
        }
        if (result.status() == ResearchStatus.NEEDS_INPUT) {
            throw new NeedsInputException(result);
        }
        throw new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                result.errorCode() + ": " + result.errorMessage());
    }

    public ResearchResult research(StudyRequest request) {
        return researchOrchestrator.run(request);
    }
}
