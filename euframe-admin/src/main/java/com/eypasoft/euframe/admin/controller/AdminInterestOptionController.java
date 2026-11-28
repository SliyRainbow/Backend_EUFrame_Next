package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.recommendation.interest.application.port.in.ManageInterestOptionsUseCase;
import com.eypasoft.euframe.recommendation.interest.application.query.InterestOptionView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 兴趣引导的选项：新用户第一次进首页时可以从里面挑几个感兴趣的。和标签治理同属内容运营，编辑即可维护。
 *
 * <p>只依赖推荐模块的入站端口——admin 是 BFF。选项是运营级小数据，整份读写，不分页。</p>
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/recommendation/interests")
@Validated
public class AdminInterestOptionController {
    private final ManageInterestOptionsUseCase options;

    public AdminInterestOptionController(ManageInterestOptionsUseCase options) {
        this.options = options;
    }

    @GetMapping(produces = "application/json")
    public ApiData<List<InterestOptionView>> list() {
        return new ApiData<>(options.listOptions());
    }

    /** 整份替换，列表顺序就是展示顺序。 */
    @PutMapping(produces = "application/json")
    public ApiData<List<InterestOptionView>> replace(@Valid @RequestBody OptionsRequest request) {
        return new ApiData<>(options.replaceOptions(request.tagIds()));
    }

    record OptionsRequest(
            @NotNull @Size(max = ManageInterestOptionsUseCase.MAX_OPTIONS) List<@NotNull @Positive Long> tagIds
    ) { }
}
