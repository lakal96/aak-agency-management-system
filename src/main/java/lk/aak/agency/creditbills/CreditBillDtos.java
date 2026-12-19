package lk.aak.agency.creditbills;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class CreditBillDtos {
    private CreditBillDtos() { }

    public record PaymentIn(BigDecimal amount, String method, String chequeNo, LocalDate chequeDate, LocalDate receivedOn, String note) { }

    public record ReverseIn(String reason) { }

    public record PaymentOut(Long id, BigDecimal amount, String method, String chequeNo, LocalDate chequeDate, LocalDate receivedOn, String note,
                             String recordedBy, LocalDateTime recordedAt, boolean reversed, String reversedBy, LocalDateTime reversedAt, String reversalNote) { }

    public record BillOut(Long id, String billNo, String shopName, String vehicle, LocalDate billDate, BigDecimal netAmount, BigDecimal paidAmount,
                          BigDecimal outstanding, String status, long daysOpen, List<PaymentOut> payments) { }

    public record Ageing(BigDecimal upTo7, BigDecimal from8to14, BigDecimal from15to30, BigDecimal over30) { }

    public record ShopOut(String shopName, int openBills, BigDecimal outstanding, long oldestDays, Ageing ageing) { }

    public record LorryOut(String vehicle, int openBills, BigDecimal outstanding) { }

    public record Summary(LocalDate asOf, int openBills, BigDecimal outstanding, BigDecimal collectedTotal, Ageing ageing, List<LorryOut> lorries, List<ShopOut> shops) { }

    public record ConfirmedIn(boolean confirmedAsCredit) { }

    public record BackfillOut(int requestsLooked, int billsAdded) { }
}
