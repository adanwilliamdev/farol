package com.farol.repository;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.jpa.repository.Modifying;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.farol.domain.Monitor;

public interface MonitorRepository extends JpaRepository<Monitor, UUID> {

    List<Monitor> findByUserIdOrderByCreatedAtDesc(UUID userId);

    Optional<Monitor> findByIdAndUserId(UUID id, UUID userId);

    /** Monitores exibidos na página de status pública do usuário. */
    List<Monitor> findByUserIdAndPublicVisibleTrueOrderByNameAsc(UUID userId);

    List<Monitor> findByActiveTrue();

    /**
     * Seleciona monitores vencidos travando as linhas ({@code FOR UPDATE SKIP LOCKED}): instâncias
     * concorrentes recebem conjuntos disjuntos. Deve rodar dentro de uma transação.
     */
    @Query(value = "select * from monitors where is_active = true "
            + "and (next_check_at is null or next_check_at <= :now) "
            + "order by next_check_at asc nulls first limit :limit for update skip locked",
            nativeQuery = true)
    List<Monitor> claimDue(@Param("now") Instant now, @Param("limit") int limit);

    /** Serializa o registro de checagens concorrentes do mesmo monitor. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Monitor m where m.id = :id")
    Optional<Monitor> lockById(@Param("id") UUID id);

    /** Registra o sinal; se o monitor estava fora do ar, antecipa a checagem. */
    @Transactional
    @Modifying
    @Query(value = "update monitors set last_heartbeat_at = now(), "
            + "next_check_at = case when last_status = false then null else next_check_at end "
            + "where heartbeat_token = :token and is_active", nativeQuery = true)
    int registerHeartbeat(@Param("token") String token);

    long countByUserId(UUID userId);

    @Query("select m.id from Monitor m where m.userId = :userId")
    List<UUID> findIdsByUserId(@Param("userId") UUID userId);

    long countByActiveFalse();

    long countByActiveTrueAndLastStatusTrue();

    long countByActiveTrueAndLastStatusFalse();
}
