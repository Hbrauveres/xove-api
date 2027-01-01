package dev.hbrauveres.xove.inside;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** What someone timed out is refused, said the same way whatever they tried: 403, until when and why. */
@RestControllerAdvice
class TimeOutProblems {

    @ExceptionHandler(TimedOutException.class)
    ProblemDetail timedOut(TimedOutException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, ex.getMessage());
        problem.setProperty("until", ex.timeOut().until());
        problem.setProperty("reason", ex.timeOut().reason());
        return problem;
    }
}
