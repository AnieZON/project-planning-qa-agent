package com.enterprise.iqk.controller;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import com.enterprise.iqk.domain.vo.JobPlanResponseVO;
import com.enterprise.iqk.domain.vo.JobProjectQaRequestVO;
import com.enterprise.iqk.domain.vo.JobProjectQaResponseVO;
import com.enterprise.iqk.job.JobProjectPlanService;
import com.enterprise.iqk.job.JobProjectQaService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/job-agent")
@RequiredArgsConstructor
public class JobProjectAgentController {
    private final JobProjectPlanService jobProjectPlanService;
    private final JobProjectQaService jobProjectQaService;

    @PostMapping(value = "/plan", produces = MediaType.APPLICATION_JSON_VALUE)
    public JobPlanResponseVO plan(@RequestBody JobPlanRequestVO request) {
        return jobProjectPlanService.plan(request);
    }

    @PostMapping(value = "/plan/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> planStream(@RequestBody JobPlanRequestVO request) {
        return jobProjectPlanService.stream(request);
    }

    @PostMapping(value = "/project/qa", produces = MediaType.APPLICATION_JSON_VALUE)
    public JobProjectQaResponseVO projectQa(@RequestBody JobProjectQaRequestVO request) {
        return jobProjectQaService.answer(request);
    }
}
