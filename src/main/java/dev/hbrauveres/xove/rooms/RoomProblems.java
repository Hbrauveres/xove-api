package dev.hbrauveres.xove.rooms;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** What keeps someone out of a room, or the whole room from something, said the same way wherever it is. */
@RestControllerAdvice
class RoomProblems {

    @ExceptionHandler(BannedException.class)
    ProblemDetail banned(BannedException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, ex.getMessage());
        problem.setProperty("banned", ex.banned());
        return problem;
    }

    @ExceptionHandler(RestrictedException.class)
    ProblemDetail restricted(RestrictedException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.LOCKED, ex.getMessage());
        problem.setProperty("restriction", ex.restriction());
        return problem;
    }
}
