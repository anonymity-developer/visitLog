package com.visitlog.api.day;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.PageQuery;

@RestController
@RequestMapping("/api/v1/days")
class DayController {

    private final DayService days;

    DayController(DayService days) {
        this.days = days;
    }

    @GetMapping("/page")
    PageQuery.Page<DayDto> page(CurrentUser user,
                                @RequestParam(required = false) String order,
                                @RequestParam(required = false) String limit,
                                @RequestParam(required = false) String cursor,
                                @RequestParam(required = false) String from,
                                @RequestParam(required = false) String to) {
        return days.page(user, PageQuery.parse(order, limit), cursor, from, to);
    }
}
