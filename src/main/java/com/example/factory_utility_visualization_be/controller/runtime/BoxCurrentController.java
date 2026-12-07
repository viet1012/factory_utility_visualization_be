package com.example.factory_utility_visualization_be.controller.runtime;

import com.example.factory_utility_visualization_be.dto.runtime.current.BoxCurrentDto;
import com.example.factory_utility_visualization_be.service.runtime.BoxCurrentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/utility")
@RequiredArgsConstructor
public class BoxCurrentController {

	private final BoxCurrentService service;

	// live current / load % of every cabinet in F2_Utility_Box_Master
	// (facId optional: omitted = every fac)
	@GetMapping("/box-current")
	public ResponseEntity<List<BoxCurrentDto>> getBoxCurrent(
			@RequestParam(required = false) String facId
	) {
		return ResponseEntity.ok(service.getBoxCurrents(facId));
	}
}
