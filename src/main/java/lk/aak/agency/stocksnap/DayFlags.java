package lk.aak.agency.stocksnap;

import jakarta.persistence.*;
import lk.aak.agency.util.BusinessTime;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** What Month End says is done for one lorry on one day (the latest reading replaces the earlier one for that day and lorry). */
@Entity
@Table(name = "day_flags")
public class DayFlags {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "for_date", nullable = false)
    private LocalDate forDate;

    @Column(name = "vehicle_code", nullable = false, length = 60)
    private String vehicleCode;

    @Column(nullable = false) private boolean loading;
    @Column(nullable = false) private boolean reservation;
    @Column(nullable = false) private boolean unloading;
    @Column(name = "rd_sales", nullable = false) private boolean rdSales;
    @Column(name = "day_end", nullable = false) private boolean dayEnd;

    @Column(name = "read_at", nullable = false)
    private LocalDateTime readAt = BusinessTime.now();

    protected DayFlags() { }

    DayFlags(LocalDate forDate, String vehicleCode) {
        this.forDate = forDate;
        this.vehicleCode = vehicleCode;
    }

    void set(boolean loading, boolean reservation, boolean unloading, boolean rdSales, boolean dayEnd) {
        this.loading = loading; this.reservation = reservation; this.unloading = unloading; this.rdSales = rdSales; this.dayEnd = dayEnd;
        this.readAt = BusinessTime.now();
    }

    public LocalDate getForDate() { return forDate; }
    public String getVehicleCode() { return vehicleCode; }
    public boolean isLoading() { return loading; }
    public boolean isReservation() { return reservation; }
    public boolean isUnloading() { return unloading; }
    public boolean isRdSales() { return rdSales; }
    public boolean isDayEnd() { return dayEnd; }
    public LocalDateTime getReadAt() { return readAt; }
}
