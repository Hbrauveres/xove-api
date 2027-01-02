package dev.hbrauveres.xove.stream;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Why a stream is refused, said the same way in every room. */
@RestControllerAdvice
class StreamProblems {

    /** {@code reason: "full"} tells a page registering its stream again to stop it, rather than retry. */
    @ExceptionHandler(StreamsFullException.class)
    ProblemDetail full(StreamsFullException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setProperty("reason", "full");
        return problem;
    }

    /** {@code reason: "stopped"} tells an app registering its stream again that it was put to an end. */
    @ExceptionHandler(StreamStoppedException.class)
    ProblemDetail stopped(StreamStoppedException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setProperty("reason", "stopped");
        return problem;
    }

    @ExceptionHandler(NotYourStreamException.class)
    ProblemDetail notYours(NotYourStreamException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }
}
