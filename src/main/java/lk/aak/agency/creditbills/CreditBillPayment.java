package lk.aak.agency.creditbills;

import jakarta.persistence.*;
import lk.aak.agency.util.BusinessTime;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Money received against one credit bill. Never deleted: a mistake is reversed (who, when, why) so the trail stays complete. */
@Entity
@Table(name = "credit_bill_payment")
public class CreditBillPayment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "credit_bill_id", nullable = false)
    private CreditBill bill;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 10)
    private String method;

    @Column(name = "cheque_no", length = 40)
    private String chequeNo;

    @Column(name = "cheque_date")
    private LocalDate chequeDate;

    @Column(name = "received_on", nullable = false)
    private LocalDate receivedOn;

    @Column(length = 300)
    private String note;

    @Column(name = "recorded_by", nullable = false, length = 100)
    private String recordedBy;

    @Column(name = "recorded_at", nullable = false)
    private LocalDateTime recordedAt = BusinessTime.now();

    @Column(nullable = false)
    private boolean reversed;

    @Column(name = "reversed_by", length = 100)
    private String reversedBy;

    @Column(name = "reversed_at")
    private LocalDateTime reversedAt;

    @Column(name = "reversal_note", length = 300)
    private String reversalNote;

    @Column(name = "cbl_entered_at")
    private LocalDateTime cblEnteredAt;

    protected CreditBillPayment() { }

    CreditBillPayment(CreditBill bill, BigDecimal amount, String method, String chequeNo, LocalDate chequeDate, LocalDate receivedOn, String note, String recordedBy) {
        this.bill = bill;
        this.amount = amount;
        this.method = method;
        this.chequeNo = chequeNo;
        this.chequeDate = chequeDate;
        this.receivedOn = receivedOn;
        this.note = note;
        this.recordedBy = recordedBy;
    }

    void reverse(String by, String why) {
        this.reversed = true;
        this.reversedBy = by;
        this.reversedAt = BusinessTime.now();
        this.reversalNote = why;
    }

    public Long getId() { return id; }
    public CreditBill getBill() { return bill; }
    public BigDecimal getAmount() { return amount; }
    public String getMethod() { return method; }
    public String getChequeNo() { return chequeNo; }
    public LocalDate getChequeDate() { return chequeDate; }
    public LocalDate getReceivedOn() { return receivedOn; }
    public String getNote() { return note; }
    public String getRecordedBy() { return recordedBy; }
    public LocalDateTime getRecordedAt() { return recordedAt; }
    public boolean isReversed() { return reversed; }
    public String getReversedBy() { return reversedBy; }
    public LocalDateTime getReversedAt() { return reversedAt; }
    public String getReversalNote() { return reversalNote; }
    public LocalDateTime getCblEnteredAt() { return cblEnteredAt; }
}
