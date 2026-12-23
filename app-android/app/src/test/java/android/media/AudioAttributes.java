package android.media;

/**
 * Solo para las pruebas en la PC: la de Android no hace nada fuera de un celular (cada paso del
 * armador devuelve null) y la app no podría ni abrirse. La app usa siempre la del celular.
 */
public class AudioAttributes {

    public static final int USAGE_ALARM = 4;
    public static final int CONTENT_TYPE_SONIFICATION = 4;

    public static class Builder {

        public Builder setUsage(int uso) {
            return this;
        }

        public Builder setContentType(int tipo) {
            return this;
        }

        public AudioAttributes build() {
            return new AudioAttributes();
        }
    }
}
