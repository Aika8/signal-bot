package io.github.signalbot.domain.model;

/** The relationship of a reporting owner to the issuer, as declared on an insider filing (SEC Form 4). */
public enum InsiderRole {
    DIRECTOR,
    OFFICER,
    TEN_PERCENT_OWNER,
    OTHER
}
