// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.identity.interfaces.rest;

import com.nexaticket.identity.application.command.SavedEventsHandler;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /v1/me/saved-events} — sự kiện đã lưu, dùng chung cho web và app.
 *
 * <p>PUT/DELETE theo slug đều idempotent: bấm lưu hai lần, hay mạng chập chờn làm client gửi lại,
 * đều ra cùng một kết quả.
 */
@RestController
@RequestMapping("/v1/me/saved-events")
public class SavedEventsController {

    private final SavedEventsHandler handler;

    public SavedEventsController(SavedEventsHandler handler) {
        this.handler = handler;
    }

    @GetMapping
    public SavedEvents list() {
        return new SavedEvents(handler.list());
    }

    @PutMapping("/{slug}")
    public SavedEvents save(@PathVariable String slug) {
        return new SavedEvents(handler.save(slug));
    }

    @DeleteMapping("/{slug}")
    public SavedEvents remove(@PathVariable String slug) {
        return new SavedEvents(handler.remove(slug));
    }

    @PostMapping("/merge")
    public SavedEvents merge(@Valid @RequestBody MergeRequest request) {
        return new SavedEvents(handler.merge(request.slugs()));
    }

    public record SavedEvents(List<String> slugs) {}

    /** Trần 200 phần tử chặn payload phình to; handler còn cắt tiếp về 60. */
    public record MergeRequest(@NotNull @Size(max = 200) List<String> slugs) {}
}
