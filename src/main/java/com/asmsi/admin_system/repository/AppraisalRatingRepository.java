package com.asmsi.admin_system.repository;

import com.asmsi.admin_system.entity.AppraisalRating;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

/** Oldest first: when the website and the office server both saved a score while apart, the newest one counts. */
public interface AppraisalRatingRepository extends JpaRepository<AppraisalRating, Long> {
    List<AppraisalRating> findByAppraisalIdOrderByUpdatedAtAscIdAsc(Long appraisalId);
    List<AppraisalRating> findByRaterIdOrderByUpdatedAtAscIdAsc(Long raterId);
}
