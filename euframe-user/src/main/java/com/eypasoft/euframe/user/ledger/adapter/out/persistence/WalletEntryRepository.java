package com.eypasoft.euframe.user.ledger.adapter.out.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface WalletEntryRepository extends JpaRepository<WalletEntry, Long> {
    Page<WalletEntry> findByUserIdAndAssetTypeOrderByCreatedAtDescIdDesc(
            Long userId, String assetType, Pageable pageable);

    boolean existsByUserIdAndAssetTypeAndBusinessKey(Long userId, String assetType, String businessKey);
    @Query("""
            select e from WalletEntry e where e.userId=:userId
                and e.assetType in ('BALANCE','POINTS') and e.businessKey=:businessKey
            """)
    java.util.List<WalletEntry> findByUserIdAndBusinessKey(Long userId, String businessKey);
}
