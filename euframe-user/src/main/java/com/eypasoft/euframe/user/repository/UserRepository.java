package com.eypasoft.euframe.user.repository;

import com.eypasoft.euframe.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional; // 引入 Optional
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    // 登录用：根据用户名查找 (改为 Optional)
    Optional<User> findByUsername(String username);

    // 登录用：根据邮箱查找 (改为 Optional)
    Optional<User> findByEmail(String email);

    // 注册检查：是否存在
    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
    // === 搜索相关 ===
    Page<User> findByNicknameContainingIgnoreCase(String nickname, Pageable pageable);
}
