package com.eypasoft.euframe.user.repository;
import com.eypasoft.euframe.user.entity.SignInConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface SignInConfigRepository extends JpaRepository<SignInConfig, Long> {
    List<SignInConfig> findAllByOrderByDayNumberAsc();
}