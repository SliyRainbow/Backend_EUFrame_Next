package com.eypasoft.euframe.user.repository;
import com.eypasoft.euframe.user.entity.TaskRule;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TaskRuleRepository extends JpaRepository<TaskRule, Long> {
    TaskRule findByTaskCode(String taskCode);
}