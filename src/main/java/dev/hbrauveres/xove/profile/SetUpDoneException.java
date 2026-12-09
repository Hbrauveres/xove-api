package dev.hbrauveres.xove.profile;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** "Set up your profile" is already behind this person: its free name was used once. */
@ResponseStatus(HttpStatus.CONFLICT)
class SetUpDoneException extends RuntimeException {

    SetUpDoneException() {
        super("Your profile is already set up");
    }
}
