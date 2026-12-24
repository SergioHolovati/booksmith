package com.booksmith.manuscript.web;

import com.booksmith.identity.api.CurrentUser;
import com.booksmith.manuscript.internal.WritingChallenges;
import com.booksmith.manuscript.internal.WritingStatsService;
import com.booksmith.manuscript.internal.WritingStatsService.Stats;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Meta diária de palavras e sequência de dias (§4.1 do produto). O app manda o fuso do aparelho em
 * {@value #TIME_ZONE_HEADER}, para "hoje" ser o dia de quem escreve.
 */
@RestController
@RequestMapping("/api/v1/me")
@RequiredArgsConstructor
class WritingStatsController {

    static final String TIME_ZONE_HEADER = "X-Time-Zone";

    private final WritingStatsService writingStats;
    private final WritingChallenges challenges;
    private final CurrentUser currentUser;

    @GetMapping("/writing-stats")
    Stats stats(@RequestHeader(value = TIME_ZONE_HEADER, required = false) String timeZone) {
        return writingStats.stats(currentUser.id(), WritingStatsService.zone(timeZone));
    }

    /** {@code dailyWords} null tira a meta. */
    @PutMapping("/writing-goal")
    GoalResponse goal(@RequestBody GoalRequest request) {
        return new GoalResponse(writingStats.setGoal(currentUser.id(), request.dailyWords()));
    }

    /** O desafio de escrita do mês: meta, progresso, dias que faltam e quantas pessoas participam. */
    @GetMapping("/challenge")
    WritingChallenges.Challenge challenge(@RequestHeader(value = TIME_ZONE_HEADER, required = false) String timeZone) {
        return challenges.current(currentUser.id(), WritingStatsService.zone(timeZone));
    }

    /** Entra no desafio (ou troca a meta). {@code month} vazio: o do mês atual. */
    @PutMapping("/challenge")
    WritingChallenges.Challenge joinChallenge(@RequestHeader(value = TIME_ZONE_HEADER, required = false) String timeZone,
                                              @RequestBody ChallengeRequest request) {
        return challenges.join(currentUser.id(), request.month(), request.goal() == null ? 0 : request.goal(),
                WritingStatsService.zone(timeZone));
    }

    @DeleteMapping("/challenge")
    WritingChallenges.Challenge leaveChallenge(@RequestHeader(value = TIME_ZONE_HEADER, required = false) String timeZone,
                                               @RequestParam String month) {
        return challenges.leave(currentUser.id(), month, WritingStatsService.zone(timeZone));
    }

    record ChallengeRequest(@jakarta.validation.constraints.Size(max = 7) String month, Integer goal) {
    }

    record GoalRequest(Integer dailyWords) {
    }

    record GoalResponse(Integer dailyWords) {
    }
}
