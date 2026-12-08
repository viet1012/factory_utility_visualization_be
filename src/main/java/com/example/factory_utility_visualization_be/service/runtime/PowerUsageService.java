package com.example.factory_utility_visualization_be.service.runtime;

import com.example.factory_utility_visualization_be.dto.runtime.power.PowerCategoryReportDto;
import com.example.factory_utility_visualization_be.dto.runtime.power.PowerUsageResponseDto;
import com.example.factory_utility_visualization_be.exception.PowerUsageBadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/**
 * GET /api/utility/power-usage: validates the request and picks the cache.
 * A period counts as ended once its end is CLOSE_GRACE in the past, so the
 * last hourly History_Main rows (written after the hour ends) are in before
 * the result is cached for long.
 */
@Service
@RequiredArgsConstructor
public class PowerUsageService {

	private static final ZoneId APP_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

	private static final Duration CLOSE_GRACE = Duration.ofHours(2);

	private final PowerUsageCacheService cacheService;

	public PowerUsageResponseDto getPowerUsage(String date, String period) {
		PowerUsagePeriod usagePeriod = PowerUsagePeriod.parse(period);

		if (usagePeriod == null) {
			throw new PowerUsageBadRequestException("period must be one of: day, week, month");
		}

		LocalDateTime now = LocalDateTime.now(APP_ZONE);
		LocalDate day = parseDate(date, now.toLocalDate());

		if (day.isAfter(now.toLocalDate())) {
			throw new PowerUsageBadRequestException("date must not be in the future");
		}

		LocalDateTime periodEnd = usagePeriod.end(usagePeriod.start(day));

		return periodEnd.plus(CLOSE_GRACE).isAfter(now)
				? cacheService.getCurrent(usagePeriod, day)
				: cacheService.getClosed(usagePeriod, day);
	}

	// longest range of the category report (closed days are cached in memory)
	private static final int MAX_REPORT_DAYS = 120;

	// Report view: by category over [from, to]; default the last 30 days.
	public PowerCategoryReportDto getCategoryReport(String from, String to) {
		LocalDateTime now = LocalDateTime.now(APP_ZONE);
		LocalDate today = now.toLocalDate();

		LocalDate last = parseDate(to, today);
		LocalDate first = from == null || from.isBlank() ? last.minusDays(29) : parseDate(from, today);

		if (first.isAfter(last)) {
			throw new PowerUsageBadRequestException("from must not be after to");
		}
		if (first.isAfter(today)) {
			throw new PowerUsageBadRequestException("from must not be in the future");
		}
		if (java.time.temporal.ChronoUnit.DAYS.between(first, last) + 1 > MAX_REPORT_DAYS) {
			throw new PowerUsageBadRequestException("range must be at most " + MAX_REPORT_DAYS + " days");
		}

		return last.plusDays(1).atStartOfDay().plus(CLOSE_GRACE).isAfter(now)
				? cacheService.getCategoryCurrent(first, last)
				: cacheService.getCategoryClosed(first, last);
	}

	private LocalDate parseDate(String value, LocalDate today) {
		if (value == null || value.isBlank()) {
			return today;
		}

		try {
			return LocalDate.parse(value.trim());
		} catch (DateTimeParseException e) {
			throw new PowerUsageBadRequestException(
					"date must be yyyy-MM-dd, e.g. 2026-10-16: '" + value.trim() + "'");
		}
	}
}
