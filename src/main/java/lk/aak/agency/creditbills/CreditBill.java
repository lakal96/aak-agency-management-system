package lk.aak.agency.creditbills;

import jakarta.persistence.*;
import lk.aak.agency.util.BusinessTime;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** One bill that Connect Plus holds as CREDIT. Captured from a saved RD sales step; what has been paid so far is worked out from its payments, never typed. */
@Entity
@Table(name = "credit_bill")
public class CreditBill {

    public static final String OPEN = "OPEN";
    public static final String PARTLY_PAID = "PARTLY_PAID";
    public static final String PAID = "PAID";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "bill_no", nullable = false, length = 40)
    private String billNo;

    @Column(name = "shop_name", nullable = false, length = 160)
    private String shopName;

    @Column(name = "vehicle_code", nullable = false, length = 60)
    private String vehicleCode;

    @Column(name = "bill_date", nullable = false)
    private LocalDate billDate;

    @Column(name = "net_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal netAmount;

    @Column(name = "paid_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal paidAmount = BigDecimal.ZERO;

    @Column(nullable = false, length = 12)
    private String status = OPEN;

    @Column(name = "source_request_id")
    private Long sourceRequestId;

    @Column(name = "captured_at", nullable = false)
    private LocalDateTime capturedAt = BusinessTime.now();

    @OneToMany(mappedBy = "bill", cascade = CascadeType.ALL)
    @OrderBy("id ASC")
    private List<CreditBillPayment> payments = new ArrayList<>();

    protected CreditBill() { }

    public CreditBill(String billNo, String shopName, String vehicleCode, LocalDate billDate, BigDecimal netAmount, Long sourceRequestId) {
        this.billNo = billNo;
        this.shopName = shopName;
        this.vehicleCode = vehicleCode;
        this.billDate = billDate;
        this.netAmount = netAmount;
        this.sourceRequestId = sourceRequestId;
    }

    public BigDecimal outstanding() { return netAmount.subtract(paidAmount); }

    /** Paid amount and status always come from the payments that have not been reversed. */
    void recalculate() {
        BigDecimal paid = BigDecimal.ZERO;
        for (CreditBillPayment p : payments) if (!p.isReversed()) paid = paid.add(p.getAmount());
        this.paidAmount = paid;
        this.status = paid.signum() == 0 ? OPEN : paid.compareTo(netAmount) >= 0 ? PAID : PARTLY_PAID;
    }

    void add(CreditBillPayment p) { payments.add(p); recalculate(); }

    public Long getId() { return id; }
    public String getBillNo() { return billNo; }
    public String getShopName() { return shopName; }
    public String getVehicleCode() { return vehicleCode; }
    public LocalDate getBillDate() { return billDate; }
    public BigDecimal getNetAmount() { return netAmount; }
    public BigDecimal getPaidAmount() { return paidAmount; }
    public String getStatus() { return status; }
    public Long getSourceRequestId() { return sourceRequestId; }
    public List<CreditBillPayment> getPayments() { return payments; }
}
