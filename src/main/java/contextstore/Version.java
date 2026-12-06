package contextstore;

import java.time.Instant;

/** A fact plus the moment the next value replaced it (null while it is still current). */
record Version(Fact fact, Instant validTo) {}
