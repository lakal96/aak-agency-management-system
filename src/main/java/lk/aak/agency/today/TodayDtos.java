package lk.aak.agency.today;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** What the Today page shows. */
public final class TodayDtos {

    private TodayDtos() { }

    /** what Month End says is done for one lorry on one day; read=false when Month End has not been read for that day */
    public record Flags(boolean read, boolean loading, boolean reservation, boolean unloading, boolean rdSales, boolean dayEnd, LocalDateTime readAt) { }

    public record LorryOut(String vehicle, String shortName, boolean van, Flags today, Flags previous, Long openingPacks, LocalDateTime openingReadAt, boolean openingIsForDay,
                           Long requestId, String requestStatus, Long requestPacks, String requestSource) { }

    public record TaskOut(Long id, String kind, String status, String requestedBy, LocalDateTime createdAt, LocalDateTime finishedAt, String note) { }

    /** level: "warn" needs a person's look before going on, "info" is good to know. vehicle is null for the whole day. */
    public record WarningOut(String level, String vehicle, String code, String text) { }

    public record TodayOut(LocalDate date, LocalDate previousDate, List<LorryOut> lorries, List<TaskOut> tasks, List<WarningOut> warnings, LocalDateTime monthEndReadAt,
                           LocalDateTime presalesReadAt, boolean refreshing) { }

    public record RefreshRequest(LocalDate forDate) { }

    // ---- connector side
    public record ReadWork(Long id, String kind, LocalDate forDate) { }

    public record ReadResult(String note) { }
}
