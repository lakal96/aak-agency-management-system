package lk.aak.agency.stocksnap;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface StockSnapshotRepository extends JpaRepository<StockSnapshot, Long> {
    Optional<StockSnapshot> findFirstByScopeAndStatusOrderByIdDesc(String scope, String status);
    Optional<StockSnapshot> findFirstByScopeAndStatusAndAsOfDateOrderByIdDesc(String scope, String status, java.time.LocalDate asOfDate);
    List<StockSnapshot> findTop50ByScopeOrderByIdDesc(String scope);
}
