package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.QuotationSignoff;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

public interface QuotationSignoffRepository extends JpaRepository<QuotationSignoff, Long> {
    Optional<QuotationSignoff> findByPublicToken(String publicToken);

    /**
     * For the Approvals page: the sign-offs of quotations waiting for approval, and those this person approved,
     * checked or returned. Names and dates only (no signatures or client files), in this order:
     * quotationId, submittedBy, submittedById, submittedAt, checkerId, checkerName, checkedAt,
     * approverId, approvedAt, returnNote, returnedBy, returnedAt.
     */
    @Query("select s.quotationId, s.submittedBy, s.submittedById, s.submittedAt, s.checkerId, s.checkerName, s.checkedAt, "
            + "s.approverId, s.approvedAt, s.returnNote, s.returnedBy, s.returnedAt from QuotationSignoff s "
            + "where s.quotationId in (select q.id from Quotation q where q.status = 'FOR_APPROVAL') "
            + "or s.approverId = :me or s.checkerId = :me or (s.returnedBy = :name and s.approvedAt is null)")
    List<Object[]> forApprovals(@Param("me") Long me, @Param("name") String name);
}
