package com.asmsi.admin_system.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;

public interface StockBatchRepository extends JpaRepository<StockBatch, Long> {
    List<StockBatch> findByMaterialIdOrderByReceivedOnDescIdDesc(Long materialId);
    List<StockBatch> findByRefNo(String refNo);
    @Query("select b from StockBatch b where b.materialId = ?1 and b.qtyLeft > 0 order by b.receivedOn, b.id")
    List<StockBatch> open(Long materialId);
    @Query("select b from StockBatch b where b.qtyLeft > 0 order by b.materialId, b.receivedOn, b.id")
    List<StockBatch> allOpen();
    @Query("select count(distinct b.number) from StockBatch b where b.materialId = ?1")
    long numbers(Long materialId);
    @Query("select b.materialId, b.officeId, sum(b.qtyLeft), sum(b.qtyLeft * b.unitCost) from StockBatch b where b.qtyLeft > 0 group by b.materialId, b.officeId")
    List<Object[]> onHandByPlace();
}
