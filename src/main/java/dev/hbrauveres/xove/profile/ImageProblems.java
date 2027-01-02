package dev.hbrauveres.xove.profile;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Why an uploaded image is refused, said the same way wherever one is sent: a profile, a room. */
@RestControllerAdvice
class ImageProblems {

    @ExceptionHandler(ImageCheck.Refused.class)
    static ProblemDetail imageRefused(ImageCheck.Refused ex) {
        HttpStatus status = switch (ex.reason) {
            case "tooBig" -> HttpStatus.CONTENT_TOO_LARGE;
            case "notAnImage" -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            default -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
        return ProblemDetail.forStatusAndDetail(status, ex.getMessage());
    }

    @ExceptionHandler(ImageCrop.Refused.class)
    static ProblemDetail cropRefused(ImageCrop.Refused ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }
}
