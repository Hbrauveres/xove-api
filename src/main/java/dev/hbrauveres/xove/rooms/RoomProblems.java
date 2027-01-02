package dev.hbrauveres.xove.rooms;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** What keeps someone out of a room, said the same way at every way in. */
@RestControllerAdvice
class RoomProblems {

    @ExceptionHandler(BannedException.class)
    ProblemDetail banned(BannedException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, ex.getMessage());
        problem.setProperty("banned", ex.banned());
        return problem;
    }
}
