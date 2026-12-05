package com.chubb.apac.policy.api;

import com.chubb.apac.policy.api.generated.PoliciesApi;
import com.chubb.apac.policy.api.generated.model.FlagPoliciesRequest;
import com.chubb.apac.policy.api.generated.model.FlagPoliciesResponse;
import com.chubb.apac.policy.api.generated.model.LineOfBusiness;
import com.chubb.apac.policy.api.generated.model.Policy;
import com.chubb.apac.policy.api.generated.model.PolicyPage;
import com.chubb.apac.policy.api.generated.model.PolicyStatus;
import com.chubb.apac.policy.api.generated.model.PolicySummary;
import com.chubb.apac.policy.api.generated.model.Region;
import com.chubb.apac.policy.api.mapper.PolicyApiMapper;
import com.chubb.apac.policy.api.mapper.PolicySortParser;
import com.chubb.apac.policy.domain.model.PageQuery;
import com.chubb.apac.policy.service.PolicyFlaggingService;
import com.chubb.apac.policy.service.PolicyQueryService;
import com.chubb.apac.policy.service.PolicySummaryService;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * Implements the generated contract. Thin by design: map the request, call one service, map the result.
 * Parameter validation comes from the contract's annotations on {@link PoliciesApi}.
 */
@RestController
public class PolicyController implements PoliciesApi {

    private final PolicyQueryService queryService;
    private final PolicyFlaggingService flaggingService;
    private final PolicySummaryService summaryService;

    public PolicyController(PolicyQueryService queryService, PolicyFlaggingService flaggingService,
                            PolicySummaryService summaryService) {
        this.queryService = queryService;
        this.flaggingService = flaggingService;
        this.summaryService = summaryService;
    }

    @Override
    public ResponseEntity<PolicyPage> listPolicies(Integer page, Integer size, String sort, List<PolicyStatus> status,
                                                   List<LineOfBusiness> lineOfBusiness, List<Region> region,
                                                   LocalDate effectiveDateFrom, LocalDate effectiveDateTo, String q,
                                                   Boolean flagged, Integer expiringWithinDays) {
        var criteria = PolicyApiMapper.toCriteria(status, lineOfBusiness, region, effectiveDateFrom, effectiveDateTo,
                q, flagged, expiringWithinDays);
        var pageQuery = new PageQuery(page, size, PolicySortParser.parse(sort));
        return ResponseEntity.ok(PolicyApiMapper.toDto(queryService.search(criteria, pageQuery)));
    }

    @Override
    public ResponseEntity<Policy> getPolicyById(UUID id) {
        return ResponseEntity.ok(PolicyApiMapper.toDto(queryService.getById(id)));
    }

    @Override
    public ResponseEntity<FlagPoliciesResponse> flagPolicies(FlagPoliciesRequest request) {
        var result = flaggingService.flag(
                PolicyApiMapper.toPolicyIds(request.getPolicyIds()), request.getReason());
        return ResponseEntity.ok(PolicyApiMapper.toDto(result));
    }

    @Override
    public ResponseEntity<PolicySummary> getPolicySummary(Integer expiringWithinDays) {
        return ResponseEntity.ok(PolicyApiMapper.toDto(summaryService.getSummary(expiringWithinDays)));
    }
}
