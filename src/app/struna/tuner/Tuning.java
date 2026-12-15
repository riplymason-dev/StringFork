package app.struna.tuner;

/** A guitar tuning: six strings from low (6th) to high (1st). */
final class Tuning {
    final String name;
    final String[] notes;   // display names, low -> high
    final int[] midi;       // MIDI note numbers, low -> high

    Tuning(String name, String[] notes, int[] midi) {
        this.name = name;
        this.notes = notes;
        this.midi = midi;
    }

    float freq(int i, float a4) {
        return (float) (a4 * Math.pow(2, (midi[i] - 69) / 12.0));
    }

    String shortLabel() {
        StringBuilder sb = new StringBuilder();
        for (String n : notes) sb.append(n.replace("♭", "b"));
        return sb.toString();
    }

    String spacedLabel() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < notes.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(notes[i]);
        }
        return sb.toString();
    }

    static final Tuning[] ALL = {
        new Tuning("Стандартный строй", new String[]{"E", "A", "D", "G", "B", "E"}, new int[]{40, 45, 50, 55, 59, 64}),
        new Tuning("Drop D", new String[]{"D", "A", "D", "G", "B", "E"}, new int[]{38, 45, 50, 55, 59, 64}),
        new Tuning("На полтона ниже", new String[]{"E♭", "A♭", "D♭", "G♭", "B♭", "E♭"}, new int[]{39, 44, 49, 54, 58, 63}),
        new Tuning("На тон ниже", new String[]{"D", "G", "C", "F", "A", "D"}, new int[]{38, 43, 48, 53, 57, 62}),
        new Tuning("Drop C", new String[]{"C", "G", "C", "F", "A", "D"}, new int[]{36, 43, 48, 53, 57, 62}),
        new Tuning("DADGAD", new String[]{"D", "A", "D", "G", "A", "D"}, new int[]{38, 45, 50, 55, 57, 62}),
        new Tuning("Open G", new String[]{"D", "G", "D", "G", "B", "D"}, new int[]{38, 43, 50, 55, 59, 62}),
        new Tuning("Open D", new String[]{"D", "A", "D", "F♯", "A", "D"}, new int[]{38, 45, 50, 54, 57, 62}),
    };
}
