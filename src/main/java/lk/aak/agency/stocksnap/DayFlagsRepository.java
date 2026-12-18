package lk.aak.agency.stocksnap;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface DayFlagsRepository extends JpaRepository<DayFlags, Long> {
    Optional<DayFlags> findByForDateAndVehicleCode(LocalDate forDate, String vehicleCode);
    List<DayFlags> findByForDateBetweenOrderByForDateDescVehicleCodeAsc(LocalDate from, LocalDate to);
}
