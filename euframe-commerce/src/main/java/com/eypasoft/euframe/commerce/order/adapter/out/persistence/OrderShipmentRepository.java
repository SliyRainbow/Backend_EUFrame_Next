package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface OrderShipmentRepository extends JpaRepository<OrderShipmentEntity, Long> {

    /** 订单列表页批量装配发货记录：一次 IN，不逐单查。 */
    List<OrderShipmentEntity> findByOrderIdIn(Collection<Long> orderIds);

    /** 批量插入新订单的收货快照与承运记录（单条 PostgreSQL UNNEST INSERT）。 */
    @Modifying
    @Transactional
    @Query(value = """
            INSERT INTO commerce.order_shipment (
                order_id, receiver_name, receiver_phone, province, city, district, detail, postal_code,
                carrier, tracking_no, shipped_at, delivery_method, merchant_note, confirmed_at,
                created_at, updated_at, version
            )
            SELECT u.order_id, u.receiver_name, u.receiver_phone, u.province, u.city, u.district, u.detail, u.postal_code,
                   u.carrier, u.tracking_no, u.shipped_at, 'EXPRESS', u.merchant_note, u.confirmed_at,
                   :now, :now, 0
            FROM UNNEST(
                CAST(:orderIds AS bigint[]),
                CAST(:receiverNames AS varchar[]),
                CAST(:receiverPhones AS varchar[]),
                CAST(:provinces AS varchar[]),
                CAST(:cities AS varchar[]),
                CAST(:districts AS varchar[]),
                CAST(:details AS varchar[]),
                CAST(:postalCodes AS varchar[]),
                CAST(:carriers AS varchar[]),
                CAST(:trackingNos AS varchar[]),
                CAST(:shippedAts AS timestamptz[]),
                CAST(:merchantNotes AS varchar[]),
                CAST(:confirmedAts AS timestamptz[])
            ) AS u(
                order_id, receiver_name, receiver_phone, province, city, district, detail, postal_code,
                carrier, tracking_no, shipped_at, merchant_note, confirmed_at
            )
            """, nativeQuery = true)
    int insertBatch(@Param("orderIds") Long[] orderIds,
                    @Param("receiverNames") String[] receiverNames,
                    @Param("receiverPhones") String[] receiverPhones,
                    @Param("provinces") String[] provinces,
                    @Param("cities") String[] cities,
                    @Param("districts") String[] districts,
                    @Param("details") String[] details,
                    @Param("postalCodes") String[] postalCodes,
                    @Param("carriers") String[] carriers,
                    @Param("trackingNos") String[] trackingNos,
                    @Param("shippedAts") OffsetDateTime[] shippedAts,
                    @Param("merchantNotes") String[] merchantNotes,
                    @Param("confirmedAts") OffsetDateTime[] confirmedAts,
                    @Param("now") Instant now);
}
