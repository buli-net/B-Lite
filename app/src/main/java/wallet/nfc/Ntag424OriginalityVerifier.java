package wallet.nfc;

import java.math.BigInteger;
import java.util.Arrays;

/** Verifies the un-hashed 7-byte UID signature published by the NTAG 424 DNA Read_Sig command. */
final class Ntag424OriginalityVerifier {
    private static final BigInteger P = hexInt("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF000000000000000000000001");
    private static final BigInteger A = P.subtract(BigInteger.valueOf(3));
    private static final BigInteger N = hexInt("FFFFFFFFFFFFFFFFFFFFFFFFFFFF16A2E0B8F03E13DD29455C5C2A3D");
    private static final Point G = new Point(
            hexInt("B70E0CBD6BB4BF7F321390B94A03C1D356C21122343280D6115C1D21"),
            hexInt("BD376388B5F723FB4C22DFE6CD4375A05A07476444D5819985007E34"));
    private static final Point NXP_PUBLIC_KEY = new Point(
            hexInt("8A9B380AF2EE1B98DC417FECC263F8449C7625CECE82D9B916C992DA"),
            hexInt("209D68422B81EC20B65A66B5102A61596AF3379200599316A00A1410"));
    private static final BigInteger B = hexInt("B4050A850C04B3ABF54132565044B0B7D7BFD8BA270B39432355FFB4");

    private Ntag424OriginalityVerifier() { }

    /**
     * @param uid the permanent seven-byte UID, not a randomized four-byte anti-collision ID
     * @param signature raw 56-byte Read_Sig result: 28-byte big-endian r followed by 28-byte s
     */
    static boolean verify(byte[] uid, byte[] signature) {
        if (uid == null || uid.length != 7 || signature == null || signature.length != 56) return false;
        BigInteger r = new BigInteger(1, Arrays.copyOfRange(signature, 0, 28));
        BigInteger s = new BigInteger(1, Arrays.copyOfRange(signature, 28, 56));
        if (r.signum() <= 0 || r.compareTo(N) >= 0 || s.signum() <= 0 || s.compareTo(N) >= 0
                || !isOnCurve(NXP_PUBLIC_KEY)) return false;
        try {
            // NXP specifies M directly as H: do not SHA-hash the UID before ECDSA.
            BigInteger e = new BigInteger(1, uid);
            BigInteger w = s.modInverse(N);
            BigInteger u1 = e.multiply(w).mod(N);
            BigInteger u2 = r.multiply(w).mod(N);
            Point point = add(multiply(G, u1), multiply(NXP_PUBLIC_KEY, u2));
            return point != null && point.x.mod(N).equals(r);
        } catch (ArithmeticException invalidSignature) {
            return false;
        }
    }

    private static boolean isOnCurve(Point point) {
        if (point == null || point.x.signum() < 0 || point.x.compareTo(P) >= 0
                || point.y.signum() < 0 || point.y.compareTo(P) >= 0) return false;
        BigInteger left = point.y.multiply(point.y).mod(P);
        BigInteger right = point.x.multiply(point.x).multiply(point.x)
                .add(A.multiply(point.x)).add(B).mod(P);
        return left.equals(right);
    }

    private static Point multiply(Point point, BigInteger scalar) {
        Point result = null;
        Point addend = point;
        BigInteger k = scalar;
        while (k.signum() > 0) {
            if (k.testBit(0)) result = add(result, addend);
            addend = add(addend, addend);
            k = k.shiftRight(1);
        }
        return result;
    }

    private static Point add(Point left, Point right) {
        if (left == null) return right;
        if (right == null) return left;
        BigInteger slope;
        if (left.x.equals(right.x)) {
            if (!left.y.equals(right.y) || left.y.signum() == 0) return null;
            BigInteger numerator = left.x.multiply(left.x).multiply(BigInteger.valueOf(3)).add(A).mod(P);
            BigInteger denominator = left.y.shiftLeft(1).mod(P).modInverse(P);
            slope = numerator.multiply(denominator).mod(P);
        } else {
            BigInteger numerator = right.y.subtract(left.y).mod(P);
            BigInteger denominator = right.x.subtract(left.x).mod(P).modInverse(P);
            slope = numerator.multiply(denominator).mod(P);
        }
        BigInteger x = slope.multiply(slope).subtract(left.x).subtract(right.x).mod(P);
        BigInteger y = slope.multiply(left.x.subtract(x)).subtract(left.y).mod(P);
        return new Point(x, y);
    }

    private static BigInteger hexInt(String value) { return new BigInteger(value, 16); }

    private static final class Point {
        final BigInteger x;
        final BigInteger y;
        Point(BigInteger x, BigInteger y) { this.x = x; this.y = y; }
    }
}
