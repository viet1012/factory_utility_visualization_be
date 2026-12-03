package com.example.factory_utility_visualization_be.service.runtime;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Electricity use category of every meter (box_device_id), from
 * src/main/resources/electricity-box-category.csv = sheet "ElectricBoxUse" of
 * "Electric saving PJ_2022-MA-EM Total 2609_bb.xlsx" (assets/docs in the FE).
 *
 * CSV columns: fac, box_device_id, label, category, cost_center, source.
 * Excel category -> Category:
 *   Machine         -> MACHINING
 *   Heat treatment  -> HEAT_FURNACE
 *   Air cond        -> AIR_COND
 *   Air compressor  -> COMPRESSED_AIR
 *   Lighting - Fan  -> LIGHTING
 *   Solar (PV)      -> SOLAR (not a consumption purpose; solar devices are
 *                      already split by the SOLAR channel)
 *   anything else ("Water pump", "Cần kiểm tra", blank) and meters missing
 *   from the file -> OTHER
 *
 * Loaded once at startup; edit the CSV and restart to change the mapping.
 */
@Slf4j
@Service
public class ElectricBoxCategoryService {

	private static final String RESOURCE = "electricity-box-category.csv";

	public enum Category {
		MACHINING("Machining equipment"),
		HEAT_FURNACE("Heat furnace"),
		AIR_COND("Air conditioning"),
		COMPRESSED_AIR("Compressed air"),
		LIGHTING("Lighting - Fan"),
		OTHER("Other"),
		SOLAR("Solar (PV)");

		private final String label;

		Category(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}
	}

	/**
	 * @param label      short cabinet name (Excel "Box"), e.g. DB-03
	 * @param costCenter PRESS / GUIDE / MOLD / Common ..., null when blank
	 * @param excelCategory category text as written in the Excel
	 */
	public record BoxCategory(
			String fac,
			String boxDeviceId,
			String label,
			Category category,
			String costCenter,
			String excelCategory
	) {
	}

	// upper-case trimmed box_device_id -> row
	private final Map<String, BoxCategory> byDevice;

	public ElectricBoxCategoryService() {
		this.byDevice = load();
	}

	public boolean configured() {
		return !byDevice.isEmpty();
	}

	public Optional<BoxCategory> of(String boxDeviceId) {
		return Optional.ofNullable(byDevice.get(key(boxDeviceId)));
	}

	public static String key(String boxDeviceId) {
		return boxDeviceId == null ? "" : boxDeviceId.trim().toUpperCase(Locale.ROOT);
	}

	static Category category(String excel) {
		String value = excel == null ? "" : excel.trim().toUpperCase(Locale.ROOT);

		if (value.startsWith("MACHINE")) {
			return Category.MACHINING;
		}
		if (value.startsWith("HEAT")) {
			return Category.HEAT_FURNACE;
		}
		if (value.startsWith("AIR COND")) {
			return Category.AIR_COND;
		}
		if (value.startsWith("AIR COMP")) {
			return Category.COMPRESSED_AIR;
		}
		if (value.startsWith("LIGHT")) {
			return Category.LIGHTING;
		}
		if (value.startsWith("SOLAR")) {
			return Category.SOLAR;
		}
		return Category.OTHER;
	}

	private Map<String, BoxCategory> load() {
		ClassPathResource resource = new ClassPathResource(RESOURCE);

		if (!resource.exists()) {
			log.warn("{} not found: power-usage purposes fall back to OTHER", RESOURCE);
			return Map.of();
		}

		Map<String, BoxCategory> result = new HashMap<>();

		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {

			String line = reader.readLine(); // header

			while ((line = reader.readLine()) != null) {
				List<String> cells = parseCsvLine(line);

				if (cells.size() < 5 || cells.get(1).isBlank()) {
					continue;
				}

				String costCenter = cells.get(4).trim();

				BoxCategory row = new BoxCategory(
						cells.get(0).trim(),
						cells.get(1).trim(),
						cells.get(2).isBlank() ? cells.get(1).trim() : cells.get(2).trim(),
						category(cells.get(3)),
						costCenter.isEmpty() ? null : costCenter,
						cells.get(3).trim()
				);

				if (result.put(key(row.boxDeviceId()), row) != null) {
					log.warn("{}: duplicate box_device_id {}, last row wins", RESOURCE, row.boxDeviceId());
				}
			}
		} catch (IOException e) {
			log.error("Cannot read {}: power-usage purposes fall back to OTHER", RESOURCE, e);
			return Map.of();
		}

		log.info("Loaded {} meter categories from {}", result.size(), RESOURCE);
		return Map.copyOf(result);
	}

	// RFC 4180 subset: comma separated, "..." quoting with "" escapes
	private static List<String> parseCsvLine(String line) {
		List<String> cells = new ArrayList<>();
		StringBuilder cell = new StringBuilder();
		boolean quoted = false;

		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);

			if (quoted) {
				if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
					cell.append('"');
					i++;
				} else if (c == '"') {
					quoted = false;
				} else {
					cell.append(c);
				}
			} else if (c == '"') {
				quoted = true;
			} else if (c == ',') {
				cells.add(cell.toString());
				cell.setLength(0);
			} else {
				cell.append(c);
			}
		}

		cells.add(cell.toString());
		return cells;
	}
}
