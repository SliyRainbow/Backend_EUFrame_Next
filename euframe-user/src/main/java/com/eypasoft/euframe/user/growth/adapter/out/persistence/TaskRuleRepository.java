package com.eypasoft.euframe.user.growth.adapter.out.persistence;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TaskRuleRepository extends JpaRepository<TaskRule, Long> {
    TaskRule findByTaskCode(String taskCode);
}