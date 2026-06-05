package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.entity.Resource;
import com.eypasoft.euframe.content.repository.ResourceRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 管理后台内容审核 / 检索服务。
 *
 * 把原来 Controller 直接操作 ResourceRepository 的逻辑下沉到这里。
 * 单点责任：内容列表查询、待审筛选、审核动作（approve / reject）。
 */
@Service
public class AdminContentService {

    /** 内容状态常量 */
    public static final int STATUS_PENDING = 0;
    public static final int STATUS_PUBLISHED = 1;
    public static final int STATUS_REJECTED = 2;

    @Autowired
    private ResourceRepository resourceRepository;

    public Page<Resource> getContentList(Integer status, int page, int size) {
        PageRequest pageRequest = PageRequest.of(page - 1, size, Sort.by("createdAt").descending());
        return status != null
                ? resourceRepository.findByStatus(status, pageRequest)
                : resourceRepository.findAll(pageRequest);
    }

    public Page<Resource> getPendingContent(int page, int size) {
        return getContentList(STATUS_PENDING, page, size);
    }

    /**
     * 资源审核：approve 置为已发布、reject 置为驳回。
     * 仅做状态字段变更与持久化，不发审核结果通知（通知由 message 模块订阅事件完成）。
     */
    @Transactional
    public void review(Long resourceId, AdminDTO.ReviewRequest request) {
        Resource resource = resourceRepository.findById(resourceId).orElse(null);
        if (resource == null) throw new BusinessException("目标资源不存在或已被物理删除");

        String action = request.getAction();
        if ("approve".equalsIgnoreCase(action)) {
            resource.setStatus(STATUS_PUBLISHED);
        } else if ("reject".equalsIgnoreCase(action)) {
            resource.setStatus(STATUS_REJECTED);
        } else {
            throw new BusinessException("未定义的审核动作指令");
        }
        resourceRepository.save(resource);
    }
}
