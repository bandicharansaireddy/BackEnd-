package com.freshmart.api.admin.business;

import com.fasterxml.jackson.annotation.JsonFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class BusinessReportService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
    private final BusinessReportRepository repository;

    BusinessReportService(BusinessReportRepository repository) {
        this.repository = repository;
    }

    public record CategorySales(long id, String name, long quantitySold) {}

    public record BusinessReport(String period, String timeZone, Instant startInclusive, Instant endExclusive,
                                 @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalRevenueInr,
                                 List<CategorySales> categories) {}

    public record DashboardRevenue(BigDecimal collectedRevenueInr, long paidOrderCount, long undatedPaidOrderCount) {}

    public DashboardRevenue dashboardRevenue() {
        var totals = repository.totals(null, null);
        return new DashboardRevenue(totals.revenue(), totals.orderCount(), totals.undatedOrderCount());
    }

    public BusinessReport report(String period, LocalDate first, LocalDate next) {
        Instant start = first == null ? null : first.atStartOfDay(BUSINESS_ZONE).toInstant();
        Instant end = next == null ? null : next.atStartOfDay(BUSINESS_ZONE).toInstant();
        var totals = repository.totals(start, end);
        return new BusinessReport(period, BUSINESS_ZONE.getId(), start, end, totals.revenue(),
            repository.categories(start, end));
    }
}
