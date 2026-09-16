package com.realtimeai.runtime.instance;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/instances")
public class InstanceController {

    private final RuntimeInstanceRepository repository;

    public InstanceController(RuntimeInstanceRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public List<RuntimeInstanceEntity> list() {
        return repository.findAll();
    }
}
