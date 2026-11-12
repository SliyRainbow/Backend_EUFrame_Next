package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface SignInConfigRepository extends JpaRepository<SignInConfig, Long> {
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select config from SignInConfig config order by config.id")
    List<SignInConfig> findAllForUpdate();

    List<SignInConfig> findAllByOrderByDayNumberAsc();
}
