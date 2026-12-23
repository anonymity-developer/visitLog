package com.visitlog.api.visit;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.PageQuery;

@RestController
@RequestMapping("/api/v1/visits")
public class VisitController {

    private final VisitService visits;
    private final VisitPhotoService visitPhotos;

    public VisitController(VisitService visits, VisitPhotoService visitPhotos) {
        this.visits = visits;
        this.visitPhotos = visitPhotos;
    }

    @GetMapping
    public List<VisitDto> list(CurrentUser user,
                               @RequestParam(name = "from", required = false) String from,
                               @RequestParam(name = "to", required = false) String to,
                               @RequestParam(name = "placeId", required = false) Long placeId) {
        return visits.list(user, from, to, placeId);
    }

    @GetMapping("/page")
    public PageQuery.Page<VisitDto> page(CurrentUser user,
                                       @RequestParam(name = "order", required = false) String order,
                                       @RequestParam(name = "limit", required = false) String limit,
                                       @RequestParam(name = "cursor", required = false) String cursor,
                                       @RequestParam(name = "from", required = false) String from,
                                       @RequestParam(name = "to", required = false) String to,
                                       @RequestParam(name = "dates", required = false) String dates,
                                       @RequestParam(name = "q", required = false) String q,
                                       @RequestParam(name = "ai", defaultValue = "true") boolean ai) {
        return visits.page(user, PageQuery.parse(order, limit), cursor, from, to, dates, q, ai);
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

    @PatchMapping("/{visitId}")
    public VisitDto update(CurrentUser user, @PathVariable("visitId") long visitId,
                           @RequestBody UpdateVisitRequest request) {
        return visits.update(user, visitId, request);
    }

    /** Multipart: {@code version}, {@code order} (photo ids and {@code new:i}, cover first), optional {@code photos}. */
    @PutMapping("/{visitId}/photos")
    public VisitDto replacePhotos(CurrentUser user, @PathVariable("visitId") long visitId,
                                  @RequestParam(name = "version", required = false) Integer version,
                                  @RequestParam(name = "order", required = false) List<String> order,
                                  @RequestParam(name = "photos", required = false) List<MultipartFile> photos) {
        return visitPhotos.replace(user, visitId, version, order, photos);
    }

    @DeleteMapping("/{visitId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(CurrentUser user, @PathVariable("visitId") long visitId,
                       @RequestParam("version") int version) {
        visits.delete(user, visitId, version);
    }
}
