package com.visitlog.api.day;

import java.util.List;

import com.visitlog.api.journal.DayJournalService.Journal;
import com.visitlog.api.visit.VisitDto;

/** One day of the Days feed: its confirmed visits in time order and its journal, if any. */
public record DayDto(String localDate, List<VisitDto> visits, Journal journal) {
}
