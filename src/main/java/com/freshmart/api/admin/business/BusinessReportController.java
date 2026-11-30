package com.freshmart.api.admin.business;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;

@RestController
@RequestMapping({"/admin/business", "/api/admin/business"})
@PreAuthorize("hasRole('ADMIN')")
public class BusinessReportController {
    private final BusinessReportService reports;

    BusinessReportController(BusinessReportService reports) {
        this.reports = reports;
    }

    @GetMapping("/daily")
    public BusinessReportService.BusinessReport daily(@RequestParam(required = false) String date) {
        if (date == null || !date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid("Enter a date in YYYY-MM-DD format.");
        LocalDate day;
        try {
            day = LocalDate.parse(date);
            if (day.getYear() < 1) throw new DateTimeException("Unsupported year");
        } catch (DateTimeException ex) {
            throw invalid("Enter a valid calendar date.");
        }
        return reports.report(day.toString(), day, day.plusDays(1));
    }

    @GetMapping("/monthly")
    public BusinessReportService.BusinessReport monthly(@RequestParam(required = false) Integer month,
                                                         @RequestParam(required = false) Integer year) {
        int validYear = requireYear(year);
        if (month == null || month < 1 || month > 12) throw invalid("Enter a month from 1 to 12.");
        YearMonth period = YearMonth.of(validYear, month);
        return reports.report(period.toString(), period.atDay(1), period.plusMonths(1).atDay(1));
    }

    @GetMapping("/yearly")
    public BusinessReportService.BusinessReport yearly(@RequestParam(required = false) Integer year) {
        int validYear = requireYear(year);
        LocalDate first = LocalDate.of(validYear, 1, 1);
        return reports.report(String.valueOf(validYear), first, first.plusYears(1));
    }

    @GetMapping("/overall")
    public BusinessReportService.BusinessReport overall() {
        return reports.report("Overall", null, null);
    }

    private static int requireYear(Integer year) {
        if (year == null || year < 1 || year > 9999) throw invalid("Enter a year from 1 to 9999.");
        return year;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
