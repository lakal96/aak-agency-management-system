package lk.aak.agency.connector;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ConnectorJobRepository extends JpaRepository<ConnectorJob, Long> {
    Optional<ConnectorJob> findFirstByRequestIdOrderByIdDesc(Long requestId);
    List<ConnectorJob> findByRequestIdAndStatusIn(Long requestId, Collection<String> statuses);
    List<ConnectorJob> findByStatusInOrderByIdAsc(Collection<String> statuses);
    boolean existsByStatusIn(Collection<String> statuses);
}
