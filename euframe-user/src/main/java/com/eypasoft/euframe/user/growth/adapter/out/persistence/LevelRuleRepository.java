package com.eypasoft.euframe.user.growth.adapter.out.persistence;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRule;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface LevelRuleRepository extends JpaRepository<LevelRule, Long> {
    List<LevelRule> findAllByOrderByMinExpDesc(); // 核心：用于判定升级
    List<LevelRule> findAllByOrderByLevelAsc();   // 用于展示
}