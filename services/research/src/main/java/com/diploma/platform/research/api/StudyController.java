package com.diploma.platform.research.api;

import com.diploma.platform.research.pipeline.NeedsInputException;
import com.diploma.platform.research.pipeline.StudyService;
import com.diploma.platform.research.ResearchResult;
import com.diploma.platform.research.ResearchStatus;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class StudyController {

    private final StudyService studyService;

    public StudyController(StudyService studyService) {
        this.studyService = studyService;
    }

    @PostMapping(value = "/study", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> study(@RequestBody StudyRequest request) {
        ResearchResult result = studyService.research(request);
        if (result.status() == ResearchStatus.SUCCESS) {
            return ResponseEntity.ok(new StudyResponse(
                    result.apiModel(),
                    result.manifestYaml(),
                    result.warnings(),
                    result.confidence(),
                    result.selectedOperationIds(),
                    result.publish()));
        }
        if (result.status() == ResearchStatus.NEEDS_INPUT) {
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(NeedsInputResponse.from(result));
        }
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(result);
    }

    @ExceptionHandler(NeedsInputException.class)
    public ResponseEntity<NeedsInputResponse> needsInput(NeedsInputException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(NeedsInputResponse.from(ex.result()));
    }
}
