package com.eypasoft.euframe.user.growth.adapter.out.persistence;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface SignInConfigRepository extends JpaRepository<SignInConfig, Long> {
    List<SignInConfig> findAllByOrderByDayNumberAsc();
}