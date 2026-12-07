package dev.hbrauveres.xove.profile;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface ProfileOriginalRepository extends JpaRepository<ProfileOriginal, UUID> {

    /** A person's originals of one kind, newest first, without their bytes. */
    @Query("""
            select new dev.hbrauveres.xove.profile.OriginalRow(
                o.id, o.code, o.width, o.height, o.cropX, o.cropY, o.cropW, o.cropH, o.cutVersion, o.usedAt)
            from ProfileOriginal o where o.userId = :userId and o.kind = :kind order by o.usedAt desc""")
    List<OriginalRow> recent(UUID userId, ImageKind kind);

    /** One of a person's originals by its code, without its bytes. */
    @Query("""
            select new dev.hbrauveres.xove.profile.OriginalRow(
                o.id, o.code, o.width, o.height, o.cropX, o.cropY, o.cropW, o.cropH, o.cutVersion, o.usedAt)
            from ProfileOriginal o where o.code = :code and o.userId = :userId and o.kind = :kind""")
    Optional<OriginalRow> row(String code, UUID userId, ImageKind kind);

    /** Deletes one without loading its photo. */
    @Modifying
    @Query("delete from ProfileOriginal o where o.id = :id")
    void deleteRow(UUID id);

    Optional<ProfileOriginal> findByCodeAndUserIdAndKind(String code, UUID userId, ImageKind kind);

    boolean existsByCode(String code);
}
