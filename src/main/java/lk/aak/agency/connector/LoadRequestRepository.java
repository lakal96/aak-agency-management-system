package lk.aak.agency.connector;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface LoadRequestRepository extends JpaRepository<LoadRequest, Long> {
    List<LoadRequest> findByForDateBetweenOrderByForDateDescIdDesc(LocalDate from, LocalDate to);
    Optional<LoadRequest> findFirstByVehicleCodeAndForDateAndStatusNotOrderByIdDesc(String vehicleCode, LocalDate forDate, String status);
}
