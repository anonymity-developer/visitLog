package com.visitlog.api.journal;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.PageQuery;
import com.visitlog.api.journal.DayJournalService.Journal;
import com.visitlog.api.journal.DayJournalService.PutJournal;

@RestController
@RequestMapping("/api/v1/journals")
class DayJournalController {

    private final DayJournalService journals;
    private final JournalDraftService drafts;

    DayJournalController(DayJournalService journals, JournalDraftService drafts) {
        this.journals = journals;
        this.drafts = drafts;
    }

    @GetMapping
    List<Journal> list(CurrentUser user, @RequestParam(required = false) String from,
                       @RequestParam(required = false) String to) {
        return journals.list(user.id(), from, to);
    }

    @GetMapping("/page")
    PageQuery.Page<Journal> page(CurrentUser user, @RequestParam(name = "order", required = false) String order,
                                 @RequestParam(name = "limit", required = false) String limit,
                                 @RequestParam(name = "cursor", required = false) String cursor,
                                 @RequestParam(name = "from", required = false) String from,
                                 @RequestParam(name = "to", required = false) String to,
                                 @RequestParam(name = "q", required = false) String q,
                                 @RequestParam(name = "ai", defaultValue = "false") boolean ai) {
        return journals.page(user.id(), PageQuery.parse(order, limit), cursor, from, to, q, ai);
    }

    /** Optional hints from the open form: the mood picked so far and a few words the user typed. */
    record DraftRequest(String mood, String keywords) {
    }

    @PostMapping("/{date}/draft")
    JournalDraftService.Draft draft(CurrentUser user, @PathVariable String date,
                                    @RequestBody(required = false) DraftRequest request) {
        DraftRequest hints = request == null ? new DraftRequest(null, null) : request;
        return drafts.draft(user.id(), journals.parseDay(date), hints.mood(), hints.keywords());
    }

    @GetMapping("/{date}")
    Journal get(CurrentUser user, @PathVariable String date) {
        return journals.get(user.id(), journals.parseDay(date));
    }

    @PutMapping("/{date}")
    ResponseEntity<Journal> put(CurrentUser user, @PathVariable String date, @RequestBody PutJournal request) {
        Journal result = journals.save(user.id(), journals.parseDay(date), request);
        return ResponseEntity.status(request.version() == null ? HttpStatus.CREATED : HttpStatus.OK).body(result);
    }

    @DeleteMapping("/{date}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(CurrentUser user, @PathVariable String date, @RequestParam int version) {
        journals.delete(user.id(), journals.parseDay(date), version);
    }
}
