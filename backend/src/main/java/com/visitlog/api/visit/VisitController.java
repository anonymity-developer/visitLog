package com.visitlog.api.visit;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.CurrentUser;

@RestController
@RequestMapping("/api/v1/visits")
public class VisitController {

    private final VisitService visits;

    public VisitController(VisitService visits) {
        this.visits = visits;
    }

    @GetMapping
    public List<VisitDto> list(CurrentUser user,
                               @RequestParam(name = "from", required = false) String from,
                               @RequestParam(name = "to", required = false) String to,
                               @RequestParam(name = "placeId", required = false) Long placeId) {
        return visits.list(user, from, to, placeId);
    }

    @GetMapping("/map")
    public List<MapPinDto> map(CurrentUser user,
                               @RequestParam(name = "from", required = false) String from,
                               @RequestParam(name = "to", required = false) String to) {
        return visits.map(user, from, to);
    }

    @GetMapping("/{visitId}")
    public VisitDto get(CurrentUser user, @PathVariable("visitId") long visitId) {
        return visits.get(user, visitId);
    }
}
