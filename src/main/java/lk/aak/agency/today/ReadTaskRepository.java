package lk.aak.agency.today;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ReadTaskRepository extends JpaRepository<ReadTask, Long> {
    Optional<ReadTask> findFirstByStatusOrderByIdAsc(String status);
    List<ReadTask> findByStatusIn(List<String> statuses);
    List<ReadTask> findByForDateOrderByIdDesc(LocalDate forDate);
    Optional<ReadTask> findFirstByKindAndForDateAndStatusInOrderByIdDesc(String kind, LocalDate forDate, List<String> statuses);
    Optional<ReadTask> findFirstByKindAndForDateAndStatusOrderByIdDesc(String kind, LocalDate forDate, String status);
}
