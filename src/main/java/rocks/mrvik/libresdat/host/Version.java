package rocks.mrvik.libresdat.host;

final class Version {
    static final String VERSION = "0.1.0";

    /**
     * Verze protokolu mezi rozšířením a hostem (úvodní zpráva libresdat-hello a zprávy po ní).
     * Rozšíření a host spolupracují, když mají stejnou verzi protokolu, i když jsou z různých
     * vydání. Zvýšit při každé změně zpráv, které by druhá strana nerozuměla, a při bezpečnostní
     * opravě, která se má vynutit i druhé straně (starší pak spolupráci odmítne); stejné číslo
     * je v extension/policy.js (LIBRESDAT_PROTOCOL), shodu hlídá test rozšíření.
     */
    static final int PROTOCOL = 1;

    private Version() {
    }
}
