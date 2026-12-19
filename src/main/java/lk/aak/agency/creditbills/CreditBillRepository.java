package lk.aak.agency.creditbills;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

public interface CreditBillRepository extends JpaRepository<CreditBill, Long> {
    boolean existsByVehicleCodeAndBillDateAndBillNo(String vehicleCode, LocalDate billDate, String billNo);
    List<CreditBill> findByStatusInOrderByBillDateAscIdAsc(List<String> statuses);
    List<CreditBill> findAllByOrderByBillDateDescIdDesc();
}
