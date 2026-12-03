package dev.hbrauveres.xove.profile;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface NameChangeRepository extends JpaRepository<NameChange, UUID> {

    /** Newest first; a page of them is enough to find the last 5 distinct names. */
    List<NameChange> findTop20ByUserIdOrderByChangedAtDesc(UUID userId);

    List<NameChange> findByUserIdAndChangedAtAfterOrderByChangedAtAsc(UUID userId, Instant after);

    List<NameChange> findByUserIdAndHiddenFalse(UUID userId);

    List<NameChange> findByUserIdAndHiddenTrueOrderByChangedAtDesc(UUID userId);
}
