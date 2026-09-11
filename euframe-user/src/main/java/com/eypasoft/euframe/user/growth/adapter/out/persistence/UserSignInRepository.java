package com.eypasoft.euframe.user.growth.adapter.out.persistence;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignIn;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface UserSignInRepository extends JpaRepository<UserSignIn, Long> {
    Optional<UserSignIn> findByUserId(Long userId);
}