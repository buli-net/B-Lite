package wallet.classicgames;

/** Immutable catalogue entry for one built-in game. */
public final class ClassicGameInfo {
    public final String id;
    public final int titleRes;
    public final int descriptionRes;
    public final int categoryRes;
    public final int number;

    public ClassicGameInfo(String id, int titleRes, int descriptionRes, int categoryRes, int number) {
        this.id = id;
        this.titleRes = titleRes;
        this.descriptionRes = descriptionRes;
        this.categoryRes = categoryRes;
        this.number = number;
    }
}
