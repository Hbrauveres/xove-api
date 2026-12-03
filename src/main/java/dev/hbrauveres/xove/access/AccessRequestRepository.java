package dev.hbrauveres.xove.access;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccessRequestRepository extends JpaRepository<AccessRequest, UUID> {

    List<AccessRequest> findByStatusOrderByCreatedAtAsc(AccessRequestStatus status);

    Optional<AccessRequest> findByUserIdAndStatus(UUID userId, AccessRequestStatus status);
}
