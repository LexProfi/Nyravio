/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.chat;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/shared")
public class SharedThreadController {

    private final SharingService sharing;
    private final SharedEndpointRateLimiter limiter;

    SharedThreadController(SharingService sharing,
                           SharedEndpointRateLimiter limiter) {
        this.sharing = sharing;
        this.limiter = limiter;
    }

    public record View(SharedThreadResponse thread, List<SharedMessageResponse> content, boolean more) {}

    @GetMapping("/view")
    public ResponseEntity<View> view(@RequestHeader(value = "X-Share-Key", required = false) String key,
                                    Pageable pageable, HttpServletRequest request) {
        return response(resolve(key, request, thread -> {
            var page = page(thread, pageable, request);
            return new View(thread.thread(), page.getContent(), page.hasNext());
        }));
    }

    @GetMapping("/view/thread")
    public ResponseEntity<SharedThreadResponse> getSharedThread(
            @RequestHeader(value = "X-Share-Key", required = false) String key, HttpServletRequest request) {
        return response(resolve(key, request, PublicationSnapshots.Published::thread));
    }

    @GetMapping("/view/messages")
    public ResponseEntity<Page<SharedMessageResponse>> getSharedMessages(
            @RequestHeader(value = "X-Share-Key", required = false) String key, Pageable pageable,
            HttpServletRequest request) {
        return response(resolve(key, request, thread -> page(thread, pageable, request)));
    }

    private <T> T resolve(String key, HttpServletRequest request, java.util.function.Function<PublicationSnapshots.Published, T> projection) {
        limiter.checkRate(request.getRemoteAddr());
        return sharing.read(key, request.getRemoteAddr(), projection);
    }

    private static <T> ResponseEntity<T> response(T body) {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store")
                .header("Referrer-Policy", "no-referrer").body(body);
    }

    private Page<SharedMessageResponse> page(PublicationSnapshots.Published snapshot, Pageable pageable, HttpServletRequest request) {
        if (pageable.getPageNumber() > 0 && !snapshot.thread().snapshotRevision()
                .equals(request.getHeader("X-Snapshot-Revision"))) throw new ThreadNotFoundException();
        var order = pageable.getSort().getOrderFor("createdAt");
        var list = snapshot.messages();
        if (order != null && order.isDescending()) list = list.reversed();
        var capped = org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(),
                Math.min(pageable.getPageSize(), 50), pageable.getSort());
        int from = (int) Math.min(capped.getOffset(), list.size());
        return new org.springframework.data.domain.PageImpl<>(
                list.subList(from, Math.min(from + capped.getPageSize(), list.size())), capped, list.size());
    }
}
