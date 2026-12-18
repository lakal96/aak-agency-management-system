package lk.aak.agency.stocksnap;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StockDifferenceRepository extends JpaRepository<StockDifference, Long> {
    List<StockDifference> findTop200ByOrderByIdDesc();
    List<StockDifference> findByStatusOrderByIdDesc(String status);
}
