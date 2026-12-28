package multa.companion;

/** Something that takes time. Called once per game tick; null means "not finished yet". */
interface Job {
    String FAILED = "failed: ";

    String tick();

    default void cancel() {}

    /** One line about how far it is, for the board and for an interruption. */
    default String progress() {
        return "";
    }

    static boolean ok(String result) {
        return result != null && !result.startsWith(FAILED);
    }

    /** A job made of smaller ones: next() is asked again each time the last one has ended. */
    abstract class Script implements Job {
        protected Job child;
        /** What the last small job reported. */
        protected String last = "";

        private String end;

        /** The next small job; or null after done(...) or fail(...). */
        abstract Job next();

        protected final Job done(String text) {
            end = text;
            return null;
        }

        protected final Job fail(String why) {
            end = why.startsWith(FAILED) ? why : FAILED + why;
            return null;
        }

        @Override
        public final String tick() {
            for (int i = 0; i < 40; i++) {
                if (child != null) {
                    String r = child.tick();
                    if (r == null) {
                        return null;
                    }
                    last = r;
                    child = null;
                }
                child = next();
                if (end != null) {
                    child = null;
                    return end;
                }
                if (child == null) {
                    return null;
                }
            }
            return null;
        }

        @Override
        public void cancel() {
            if (child != null) {
                child.cancel();
            }
        }

        @Override
        public String progress() {
            return child == null ? "" : child.progress();
        }
    }

    static Job pause(int ticks) {
        return new Job() {
            int left = ticks;

            @Override
            public String tick() {
                return left-- > 0 ? null : "ok";
            }
        };
    }
}
