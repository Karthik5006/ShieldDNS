package app.shielddns;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Read-only hash set. One unsigned length byte per ASCII name, no String retained per key. */
final class PackedDomains extends AbstractSet<String> {
    private final byte[] text;
    private final int[] slots;
    private final int count;

    PackedDomains(Set<String> names) {
        count=names.size();
        int length=0;
        for (String name:names) length+=name.length()+1;
        text=new byte[length];
        int capacity=1;
        while (capacity<count*1.6) capacity*=2;
        slots=new int[capacity];
        int offset=0;
        for (String name:names) {
            int bucket=bucket(name);
            while (slots[bucket]!=0) bucket=(bucket+1)&(slots.length-1);
            slots[bucket]=offset+1;
            text[offset++]=(byte)name.length();
            for(int i=0;i<name.length();i++) text[offset++]=(byte)name.charAt(i);
        }
    }

    private int bucket(String name) {
        int h=name.hashCode();
        return (h^(h>>>16)) & (slots.length-1);
    }

    @Override public int size() { return count; }
    int arrayBytes() { return text.length+4*slots.length; }

    @Override public boolean contains(Object key) {
        if (!(key instanceof String)) return false;
        String name=(String)key;
        for (int b=bucket(name);slots[b]!=0;b=(b+1)&(slots.length-1)) {
            int p=slots[b]-1;
            if ((text[p]&255)!=name.length()) continue;
            int i=0;
            while (i<name.length() && name.charAt(i)==text[p+1+i]) i++;
            if (i==name.length()) return true;
        }
        return false;
    }

    @Override public Iterator<String> iterator() {
        return new Iterator<String>() {
            int pos;
            public boolean hasNext() { return pos<text.length; }
            public String next() {
                if (!hasNext()) throw new NoSuchElementException();
                int n=text[pos++]&255;
                String name=new String(text,pos,n,StandardCharsets.US_ASCII);
                pos+=n;
                return name;
            }
        };
    }
}
