package local.n5panel;

import android.content.Context;
import android.util.Base64;

import com.airoha.libNativePeq.NativePeq;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class N5EqProfiles {
    // N5 Hybrid real-time PEQ payloads observed on firmware 4.9.0.
    private static final String[] PAYLOADS = {
        // Studio
        "AAQAAAABAGcACgCQawAiZZgAnCtkAIi2hABbM3cAzf9/AP862wC9CDAAVjrbAL0IMABW/38A/0GCALKlewB5YoIAGWR7AJ//" +
        "fwD/sokAOgdvAJKyiQA6B28Akv9/AP9MlACrc2AAuEyUAKtzYAC4/38A/yCrAHGcSQBHIKsAcZxJAEf/fwD/ZTwATZA5AMtl" +
        "PABNkDkAy/9/AP+NgADK534AIp6AANjFfgAH/38A/xaBAE/dfQCvN4EAU5t9AKb/fwD/QoAAyHt/AB9TgADwWH8Azb4EANMF" +
        "AGcACgCQawAiYpYAwMxnALBRggCshXsAgP9/AP8gqwBxnEkARyCrAHGcSQBH/38A/x6BADjNfQDfLoEAuKx9AN3/fwD/toQA" +
        "WzN3AM22hABbM3cAzf9/AP+yiQA6B28AkrKJADoHbwCS/38A/0yUAKtzYAC4TJQAq3NgALj/fwD/OtsAvQgwAFY62wC9CDAA" +
        "Vv9/AP9GgAC1c38ARE+AAEZifwAi/38A/4qAAHPtfgCwm4AAG8x+AGD/fwD/IYAAV71/AH4pgADwrH8AS8AEAK4CAGcACgCQ" +
        "awAiEJgA6sBkADdRhACS5HcAvP9/AP9W0wC/pTIABVbTAL+lMgAF/38A/xGCAPv+ewCUL4IA18J7ANP/fwD/3ogAr1BwAPTe" +
        "iACvUHAA9P9/AP+HkgA3qmIAyIeSADeqYgDI/38A/1GnAKrMTADNUacAqsxMAM3/fwD/qSwAQaUyAAWpLABBpTIABf9/AP+C" +
        "gAA3/X4A3ZGAAOTefgCB/38A//+AAH0JfgC7HYEA3cx9APj/fwD/PYAAV4V/AOZNgAAcZn8AW78EACAGAGcACgCQawAiOZYA" +
        "mRloAK4gggC04XsAHv9/AP9RpwCqzEwAzVGnAKrMTADN/38A/waBAMP7fQAuFYEA8tx9AM//fwD/UYQAkuR3ALxRhACS5HcA" +
        "vP9/AP/eiACvUHAA9N6IAK9QcAD0/38A/4eSADeqYgDIh5IAN6piAMj/fwD/VtMAv6UyAAVW0wC/pTIABf9/AP9AgADzfn8A" +
        "rUiAANJufwDu/38A/3+AACYDfwDkjoAAduV+AEP/fwD/HoAAoMJ/AOQmgACHs38AFsAEANU=",
        // Bass
        "AAQAAAABAGcACgCQawAivpQA8/JqAIo7gACRiX8Ai/9/AP+8gABciX4A/neAAJkTfwCF/38A/6iCAI/XegCeBoIADRx8ANb/" +
        "fwD/XIEASVF9ALb4gADVGH4AqP9/AP+yiQA6B28AkrKJADoHbwCS/38A/0yUAKtzYAC4TJQAq3NgALj/fwD/IKsAcZxJAEcg" +
        "qwBxnEkAR/9/AP862wC9CDAAVjrbAL0IMABW/38A/9WEAP70dgBcl4QAjXF3AJH/fwD/ZTwATZA5AMtlPABNkDkAy9IEANMF" +
        "AGcACgCQawAil5QAZUFrADkdgAC6xH8AuP9/AP9egAAcRH8AdjuAAJGJfwCL/38A/1KBAKdkfQD8/4AA5Ap+AIj/fwD/rYAA" +
        "xqd+AAl7gACXC38Aaf9/AP+2hABbM3cAzbaEAFszdwDN/38A/7KJADoHbwCSsokAOgdvAJL/fwD/TJQAq3NgALhMlACrc2AA" +
        "uP9/AP8gqwBxnEkARyCrAHGcSQBH/38A/2KCABlkewCfQYIAsqV7AHn/fwD/OtsAvQgwAFY62wC9CDAAVsoEALoCAGcACgCQ" +
        "awAiuJQAhf9qAE82gAC2k38AJ/9/AP+tgAAJqH4AOW2AANAmfwCr/38A/3CCAMlAewDf24EACGx8AIn/fwD/P4EA4Yh9AO7k" +
        "gABeP34A+v9/AP/eiACvUHAA9N6IAK9QcAD0/38A/4eSADeqYgDIh5IAN6piAMj/fwD/UacAqsxMAM1RpwCqzEwAzf9/AP9W" +
        "0wC/pTIABVbTAL+lMgAF/38A/26EANKqdwAcNYQAGR14AM3/fwD/qSwAQaUyAAWpLABBpTIABdEEAIMGAGcACgCQawAilJQA" +
        "LkdrAKAbgABOyX8AiP9/AP9WgAB1U38AqDaAALaTfwAn/38A/zeBAAOafQCr6oAA3TJ+AP3/fwD/n4AAocJ+AO5xgAB9H38A" +
        "Nv9/AP9RhACS5HcAvFGEAJLkdwC8/38A/96IAK9QcAD03ogAr1BwAPT/fwD/h5IAN6piAMiHkgA3qmIAyP9/AP9RpwCqzEwA" +
        "zVGnAKrMTADN/38A/y+CANfCewDTEYIA+/57AJT/fwD/VtMAv6UyAAVW0wC/pTIABcoEABE=",
        // Club
        "AAQAAAABAGcACgCQawAitpQAZwNrAKJCgADIe38AH/9/AP9vOgAaiTMAyUI+AC5KPwAB/38A/y6sAJIaRwCcG6oAHAlMAA//" +
        "fwD/5dsAzdUsAGOT2gBTKTMAyv9/AP+jgABru34A4ImAANLvfgAS/38A/zeBAFObfQCmFoEAT919AK//fwD/UYIArIV7AIBR" +
        "ggCshXsAgP9/AP+2hABbM3cAzbaEAFszdwDN/38A/7KJADoHbwCSsokAOgdvAJL/fwD/TJQAq3NgALhMlACrc2AAuGYFAGkF" +
        "AGcACgCQawAik5QAHElrAMshgABXvX8Afv9/AP+U3ABakSkAw+/ZALk5NgAE/38A/xSVAInTXgAvjZMASAJiAJP/fwD/LqwA" +
        "khpHAJwbqgAcCUwAD/9/AP9RgACTXX8AiUSAALd3fwBA/38A/5uAABvMfgBgioAAc+1+ALD/fwD/JoEAWr19AJomgQBavX0A" +
        "mv9/AP9RggCshXsAgFGCAKyFewCA/38A/7aEAFszdwDNtoQAWzN3AM3/fwD/sokAOgdvAJKyiQA6B28AklIFALICAGcACgCQ" +
        "awAisJQAqg9rAAU9gABXhX8A5v9/AP8SKwCzSiwAyy0uALq2OADm/38A/1uoAI1mSgDCUKYAzR5PAAD/fwD/H9QA2oAvAJeS" +
        "0gAqtzUAWP9/AP+WgAAZ1n4AF36AAJEFfwAp/38A/x2BAN3MfQD4/4AAfQl+ALv/fwD/IIIAtOF7AB4gggC04XsAHv9/AP9R" +
        "hACS5HcAvFGEAJLkdwC8/38A/96IAK9QcAD03ogAr1BwAPT/fwD/h5IAN6piAMiHkgA3qmIAyGsFACcGAGcACgCQawAikJQA" +
        "Pk9rAIAegACgwn8A5P9/AP/t1ABNSiwAy9LRAEa2OADm/38A/0STADQjYQB50pEAbiFkABz/fwD/W6gAjWZKAMJQpgDNHk8A" +
        "AP9/AP9KgADvan8AtD+AAB6CfwBX/38A/46AAHblfgBDf4AAJgN/AOT/fwD/DoEAP+x9ADYOgQA/7H0ANv9/AP8gggC04XsA" +
        "HiCCALThewAe/38A/1GEAJLkdwC8UYQAkuR3ALz/fwD/3ogAr1BwAPTeiACvUHAA9EwFABI=",
        // Extreme Bass
        "AAQAAAABAGcACgCQawAivpQA8/JqAIo7gACRiX8Ai/9/AP/BgADJf34AI3SAAEEafwA1/38A/3qBAOAUfQCH5IAA0EB+ALL/" +
        "fwD/zoIA0Yt6AAzqgQCiU3wAtf9/AP9FrQB5hEQAGB6pAI9gTgD4/38A/5TcAFqRKQDD79kAuTk2AAT/fwD/sokAOgdvAJKy" +
        "iQA6B28Akv9/AP9MlACrc2AAuEyUAKtzYAC4/38A/2U8AE2QOQDLZTwATZA5AMv/fwD/eYQAkK13ALH2hAB+s3YAM24FALAF" +
        "AGcACgCQawAil5QAZUFrADkdgAC6xH8AuP9/AP9ggADXP38AADmAAOSMfwDm/38A/72AAD2IfgAbcYAAgh9/AJP/fwD/ZoEA" +
        "Mj19AOPxgAD4Jn4AYv9/AP/llQAcIF0AgdaSACaAYwA7/38A/0WtAHmERAAYHqkAj2BOAPj/fwD/toQAWzN3AM22hABbM3cA" +
        "zf9/AP+yiQA6B28AkrKJADoHbwCS/38A/zrbAL0IMABWOtsAvQgwAFb/fwD/MoIAKMR7AJNyggD9QnsA0iwFAAICAGcACgCQ" +
        "awAiuJQAhf9qAE82gAC2k38AJ/9/AP+ygAAGnn4APWqAAL0sfwDR/38A/1yBAAhQfQCd0YAA9WR+AM//fwD/lIIAD/p6AEjB" +
        "gQDHn3wAEv9/AP9uqQB960cA01ilAOpaUQB4/38A/+3UAE1KLADL0tEARrY4AOb/fwD/3ogAr1BwAPTeiACvUHAA9P9/AP+H" +
        "kgA3qmIAyIeSADeqYgDI/38A/6ksAEGlMgAFqSwAQaUyAAX/fwD/GYQAYlV4AFmMhADebXcA4mYFADMGAGcACgCQawAilJQA" +
        "LkdrAKAbgABOyX8AiP9/AP9YgAD4Tn8AozWAACuWfwA9/38A/62AANmmfgB8aIAAODF/AMD/fwD/SYEAAHZ9ALDegAAOTH4A" +
        "m/9/AP8JlAChil8AsSWRAJqGZQD1/38A/26pAH3rRwDTWKUA6lpRAHj/fwD/UYQAkuR3ALxRhACS5HcAvP9/AP/eiACvUHAA" +
        "9N6IAK9QcAD0/38A/1bTAL+lMgAFVtMAv6UyAAX/fwD/A4IAqht8ADs/ggBoo3sArSQFAPw=",
        // Vocal
        "AAQAAAABAGcACgCQawAijKcA0MVMACMnkgAH7WQAMP9/AP+mhQCcUnUAEe+DAC/DeAAo/38A/2uLANGLawBZP4gAY/RxANf/" +
        "fwD/uKwA7dFFAPSbqQC9N00Anv9/AP9yggD9QnsA0jKCACjEewCT/38A/zrbAL0IMABWOtsAvQgwAFb/fwD/RIAAt3d/AEBR" +
        "gACTXX8Aif9/AP/NPQBm4z0AMu46APMSNQCa/38A/36AAJQFfwCQsYAA9J5+AM3/fwD/+IAA1Rh+AKhcgQBJUX0AthoFAHcF" +
        "AGcACgCQawAiz50A39JaALpwiABrkXEAx/9/AP/OggDRi3oADOqBAKJTfAC1/38A/6aFAJxSdQAR74MAL8N4ACj/fwD/e5UA" +
        "ufxdACQwkwCyw2IAhf9/AP83gQBTm30AphaBAE/dfQCv/38A/yCrAHGcSQBHIKsAcZxJAEf/fwD/IoAAT7t/AI0ogADBrn8A" +
        "q/9/AP9B2gAKszQAuTzcAKc1KwCb/38A/z+AABKCfwCKWIAA4U5/AOz/fwD/e4AAlwt/AGmtgADGp34ACc4EAJ0CAGcACgCQ" +
        "awAi86UAq+JOAO6AkAB93GYA1f9/AP8vhQDLJ3YAVpmDAI1VeQCQ/38A/3qKABoTbQAFhYcA4whzAH//fwD/46gA4ytJAOfT" +
        "pQC9PlAA0f9/AP8/ggBoo3sArQOCAKobfAA7/38A/1bTAL+lMgAFVtMAv6UyAAX/fwD/P4AAHoJ/AFdKgADvan8AtP9/AP/O" +
        "LQBgOTcAgXkrAPTnLQDQ/38A/3SAADoZfwDWo4AAd7t+AFv/fwD/5IAAXj9+APo/gQDhiH0A7gkFAPwGAGcACgCQawAiCJ0A" +
        "lxNcAOyzhwBwrHIAnP9/AP+UggAP+noASMGBAMeffAAS/38A/y+FAMsndgBWmYMAjVV5AJD/fwD/pZMA2VlgAEx7kQAK1mQA" +
        "EP9/AP8dgQDdzH0A+P+AAH0JfgC7/38A/1GnAKrMTADNUacAqsxMAM3/fwD/H4AAhMF/ABwlgABwtX8ARP9/AP8x0gCgOTcA" +
        "gYbUAAznLQDQ/38A/zmAAO6MfwC3UYAApl1/AEb/fwD/cYAAfR9/ADafgAChwn4A7soEAOo=",
        // Jazz
        "AAQAAAABAGcACgCQawAivpQA8/JqAIo7gACRiX8Ai/9/AP9hOAAZOS0ApARAALKyRAA0/38A/0bdADI+JgBfUNkADzU5AGD/" +
        "fwD/qIIAj9d6AJ4GggANHHwA1v9/AP+xgAD0nn4AzX6AAJQFfwCQ/38A/zeBAFObfQCmFoEAT919AK//fwD/LqwAkhpHAJwb" +
        "qgAcCUwAD/9/AP9MlACrc2AAuEyUAKtzYAC4/38A/1yEAF/odwA5F4UA33B2AEf/fwD/C4kAOlhwAP1migA2m20A6x4GAAMF" +
        "AGcACgCQawAil5QAZUFrADkdgAC6xH8AuP9/AP/73QAf3CIAN7TYAHMePABU/38A/2WuABrYQQDaKqgAwaRQABz/fwD/UoEA" +
        "p2R9APz/gADkCn4AiP9/AP9YgADhTn8A7D+AABKCfwCK/38A/5uAABvMfgBgioAAc+1+ALD/fwD/FJUAidNeAC+NkwBIAmIA" +
        "k/9/AP+yiQA6B28AkrKJADoHbwCS/38A/yOCAAviewDRhIIAWiB7ABL/fwD/XIQAX+h3ADkXhQDfcHYAR/kFAJcCAGcACgCQ" +
        "awAiuJQAhf9qAE82gAC2k38AJ/9/AP9rKQCiriUAiZ4vAOR7PgCR/38A/77VAOIEKQB3F9EAOKM7ACL/fwD/cIIAyUB7AN/b" +
        "gQAIbHwAif9/AP+jgAB3u34AW3SAADoZfwDW/38A/x2BAN3MfQD4/4AAfQl+ALv/fwD/W6gAjWZKAMJQpgDNHk8AAP9/AP+H" +
        "kgA3qmIAyIeSADeqYgDI/38A//6DAGmLeABpq4QAvDB3AAX/fwD/Q4gAVopxAFWGiQBD/m4A6SoGAMIGAGcACgCQawAilJQA" +
        "LkdrAKAbgABOyX8AiP9/AP+U1gBeriUAiWHQABx7PgCR/38A/4qqAHVcRQAGaaQA7oJTAGD/fwD/N4EAA5p9AKvqgADdMn4A" +
        "/f9/AP9RgACmXX8ARjmAAO6MfwC3/38A/46AAHblfgBDf4AAJgN/AOT/fwD/RJMANCNhAHnSkQBuIWQAHP9/AP/eiACvUHAA" +
        "9N6IAK9QcAD0/38A//WBAL03fAAYT4IAaYN7AKf/fwD//oMAaYt4AGmrhAC8MHcABeoFAO0=",
        // Off
        "AAQAAAABAA0AAQCQawAirpQAyBJrAOBKgADean8A8sIEAI8FAA0AAQCQawAij5QASlFrAG8lgABktX8AY8IEAI8CAA0AAQCQ" +
        "awAiqZQAqB1rAAhEgADGd38AB8IEAI8GAA0AAQCQawAijJQAu1ZrAIYigABau38AccIEAI8=",
    };

    static final String[] NAMES = {"Studio", "Bass", "Club", "Extreme Bass", "Vocal", "Jazz"};
    static final int[] FREQUENCIES = {32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    // Gain values in half-decibel steps.
    private static final int[][] ORIGINAL = {
            {-4, -2, -2, -1, 0, 0, 0, 0, 0, 0},
            {8, 8, 6, 5, 1, 0, 0, 0, 0, 0},
            {4, 3, 2, 0, 0, 0, 0, 2, 2, 4},
            {8, 9, 9, 7, -2, 0, 0, 4, 4, 0},
            {-3, -6, -6, 2, 7, 7, 6, 3, 0, -3},
            {8, 6, 2, 5, -3, -3, 0, 2, 6, 8}
    };
    static final int FIRST_CUSTOM = 7;
    static final int LAST_CUSTOM = 126;
    private static final int[] RATES = {32000, 44100, 48000, 16000, 8000, 88200, 96000};
    private static boolean nativeLoaded;

    private N5EqProfiles() {}

    static int[] original(int preset) {
        return preset >= FIRST_CUSTOM ? new int[FREQUENCIES.length] : ORIGINAL[preset].clone();
    }

    static int[] saved(Context context, int preset) {
        String value = context.getSharedPreferences("local.n5panel.eq", Context.MODE_PRIVATE)
                .getString("preset_" + preset, "");
        String[] sections = value.split(",");
        if (sections.length != FREQUENCIES.length) return original(preset);
        int[] gains = new int[FREQUENCIES.length];
        try {
            for (int i = 0; i < gains.length; i++) {
                gains[i] = Integer.parseInt(sections[i]);
                if (gains[i] < -12 || gains[i] > 12) return original(preset);
            }
            return gains;
        } catch (NumberFormatException error) {
            return original(preset);
        }
    }

    static void save(Context context, int preset, int[] gains) {
        StringBuilder value = new StringBuilder();
        for (int gain : gains) {
            if (value.length() > 0) value.append(',');
            value.append(gain);
        }
        context.getSharedPreferences("local.n5panel.eq", Context.MODE_PRIVATE)
                .edit().putString("preset_" + preset, value.toString()).apply();
    }

    static String name(Context context, int preset) {
        if (preset >= 0 && preset < NAMES.length) return NAMES[preset];
        return context.getSharedPreferences("local.n5panel.eq", Context.MODE_PRIVATE)
                .getString("name_" + preset, null);
    }

    static int newProfile(Context context, String name, int[] gains) {
        for (int preset = FIRST_CUSTOM; preset <= LAST_CUSTOM; preset++) {
            if (name(context, preset) == null) {
                save(context, preset, gains);
                rename(context, preset, name);
                return preset;
            }
        }
        return -1;
    }

    static void rename(Context context, int preset, String name) {
        if (preset < FIRST_CUSTOM || preset > LAST_CUSTOM || name.trim().isEmpty()) return;
        context.getSharedPreferences("local.n5panel.eq", Context.MODE_PRIVATE)
                .edit().putString("name_" + preset, name.trim()).apply();
    }

    static void remove(Context context, int preset) {
        if (preset < FIRST_CUSTOM || preset > LAST_CUSTOM) return;
        context.getSharedPreferences("local.n5panel.eq", Context.MODE_PRIVATE)
                .edit().remove("name_" + preset).remove("preset_" + preset).apply();
    }

    static synchronized byte[] custom(Context context, int preset, int[] gains) throws Exception {
        if (preset < FIRST_CUSTOM && java.util.Arrays.equals(gains, ORIGINAL[preset])) return payload(preset);
        if (!nativeLoaded) {
            String dir = context.getPackageManager().getApplicationInfo("local.n5panel", 0).nativeLibraryDir;
            System.load(new java.io.File(dir, "libnative-peq.so").getAbsolutePath());
            nativeLoaded = true;
        }

        ByteBuffer data = ByteBuffer.wrap(payload(preset < FIRST_CUSTOM ? preset : 0)).order(ByteOrder.LITTLE_ENDIAN);
        data.position(1);
        int rateCount = data.getShort() & 0xFFFF;
        data.position(5);
        double headroom = headroom(gains);
        for (int rateIndex = 0; rateIndex < rateCount; rateIndex++) {
            int rate = data.getShort() & 0xFFFF;
            int count = data.getShort() & 0xFFFF;
            if (rate >= RATES.length || count * 2 > data.remaining()) {
                throw new IllegalStateException("Unexpected N5 EQ coefficient layout");
            }

            NativePeq.setParam(0, RATES[rate], FREQUENCIES.length, 0, 0, 1);
            try {
                for (int band = 0; band < FREQUENCIES.length; band++) {
                    int frequency = FREQUENCIES[band];
                    NativePeq.setPeqPoint(0, band, frequency, gains[band] / 2.0, frequency);
                }
                int result = NativePeq.generateCofe(0);
                if (result != 0) throw new IllegalStateException("EQ generation failed: " + result);
                result = NativePeq.changeRescaleCofe(0, headroom);
                if (result != 0) throw new IllegalStateException("EQ gain adjustment failed: " + result);
                short[] coefficients = NativePeq.getCofeParam(0);
                if (coefficients == null || count != NativePeq.getCofeCount(0) || count != coefficients.length) {
                    throw new IllegalStateException("Unexpected N5 EQ coefficient count");
                }
                for (short coefficient : coefficients) data.putShort(coefficient);
            } finally {
                NativePeq.destroy(0);
            }
        }
        if (data.hasRemaining()) throw new IllegalStateException("Incomplete EQ coefficient payload");
        return data.array();
    }

    private static double headroom(int[] gains) {
        // Use the sum of positive bands as a conservative upper bound.
        double boost = 0;
        for (int gain : gains) boost += Math.max(0, gain) / 2.0;
        return -boost;
    }

    static byte[] payload(int preset) {
        return Base64.decode(PAYLOADS[preset], Base64.DEFAULT);
    }
}
