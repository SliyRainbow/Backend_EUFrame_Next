package com.eypasoft.euframe.user.ledger.adapter.out.persistence;

import com.eypasoft.euframe.user.ledger.adapter.out.persistence.WalletEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WalletEntryRepository extends JpaRepository<WalletEntry, Long> {
    Page<WalletEntry> findByUserIdAndAssetTypeOrderByCreatedAtDescIdDesc(
            Long userId, String assetType, Pageable pageable);

    boolean existsByUserIdAndAssetTypeAndBusinessKey(Long userId, String assetType, String businessKey);
}
