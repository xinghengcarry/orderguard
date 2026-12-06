package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.util.Reflect;
import java.util.*;

/** Startup-only repair of misplaced ordinals. The array order and enum identities never change. */
final class OrdinalRepairPlan {
    record Row(Enum<?> value, String effectId) {}
    interface Change {
        void check();
        void apply();
        void rollback();
    }
    private final List<Row> rows;
    private final int[] before;
    private final List<Integer> changed;

    OrdinalRepairPlan(List<Row> input, List<String> nativeNames) {
        if(nativeNames.isEmpty() || input.size()<nativeNames.size() || input.size()>DebuffContract.MAX_TYPES)
            throw new IllegalStateException("Debuff repair: invalid native/total count " + nativeNames.size()+"/"+input.size());
        rows=List.copyOf(input);before=new int[rows.size()];
        var names=new HashSet<String>();var effects=new HashSet<String>();
        var identities=Collections.newSetFromMap(new IdentityHashMap<Enum<?>,Boolean>());
        var edits=new ArrayList<Integer>();
        for(int i=0;i<rows.size();i++) {
            Row row=rows.get(i);Enum<?> value=row.value();
            if(value==null)throw new IllegalStateException("Debuff repair: null entry at index="+i);
            String detail="index="+i+" name="+value.name()+" ordinal="+value.ordinal()+" effect="+row.effectId();
            if(!identities.add(value)||!names.add(value.name()))throw new IllegalStateException("Debuff repair: duplicate enum identity; "+detail);
            if(row.effectId()==null||!row.effectId().matches("[a-z0-9_.-]+:[a-z0-9_./-]+")||!effects.add(row.effectId()))
                throw new IllegalStateException("Debuff repair: missing/duplicate effect identity; "+detail);
            before[i]=value.ordinal();
            if(i<nativeNames.size()) {
                if(!nativeNames.get(i).equals(value.name())||before[i]!=i)
                    throw new IllegalStateException("Debuff repair: native segment changed; "+detail);
            } else if(before[i]<nativeNames.size()||before[i]>=DebuffContract.MAX_TYPES) {
                throw new IllegalStateException("Debuff repair: extension ordinal invades native segment or exceeds budget; "+detail);
            }
            if(before[i]!=i)edits.add(i);
        }
        changed=List.copyOf(edits);
    }
    boolean needed(){return !changed.isEmpty();}
    int size(){return rows.size();}
    Enum<?>[] universe(){return rows.stream().map(Row::value).toArray(Enum<?>[]::new);}
    int index(Enum<?> value) {
        for(int i=0;i<rows.size();i++)if(rows.get(i).value()==value)return i;
        throw new IllegalStateException("Debuff cache contains an unregistered enum identity: "+value);
    }
    int oldOrdinal(String name) {
        for(int i=0;i<rows.size();i++)if(rows.get(i).value().name().equals(name))return before[i];
        throw new IllegalStateException("Debuff switch references missing identity: "+name);
    }
    int index(String name) {
        for(int i=0;i<rows.size();i++)if(rows.get(i).value().name().equals(name))return i;
        throw new IllegalStateException("Debuff switch references missing identity: "+name);
    }
    int cachedIdentity(int slot,Object[] universe,String owner) {
        int match=-1;
        for(int i=0;i<rows.size();i++)if(before[i]==slot) {
            if(match!=-1)throw new IllegalStateException("Debuff cache ambiguous old ordinal: "+owner+" slot="+slot+" identities="+rows.get(match).value().name()+","+rows.get(i).value().name());
            match=i;
        }
        if(match<0||slot>=universe.length||universe[slot]!=rows.get(match).value())
            throw new IllegalStateException("Debuff cache universe cannot prove identity: "+owner+" slot="+slot);
        return match;
    }
    List<String> descriptions() {
        return changed.stream().map(i->rows.get(i).value().name()+" ["+rows.get(i).effectId()+"] ordinal "+before[i]+" -> "+i).toList();
    }
    void checkOriginal() {
        for(int i=0;i<rows.size();i++)if(rows.get(i).value().ordinal()!=before[i])
            throw new IllegalStateException("Debuff repair: ordinal changed during preflight at index="+i);
    }
    /** A populated ambiguous slot cannot be resolved from its int value alone. */
    int[] switchValues(int[] old, String owner) {
        int[] next=new int[Math.max(old.length,rows.size())];
        Object[] universe=new Object[old.length];
        for(int i=0;i<rows.size();i++)if(before[i]<universe.length)universe[before[i]]=rows.get(i).value();
        for(int slot=0;slot<old.length;slot++)if(old[slot]!=0) {
            int target=cachedIdentity(slot,universe,owner);
            next[target]=old[slot];
        }
        return next;
    }
    /** Preflight all state before the first write; roll back only our attempted writes. */
    void commit(List<Change> changes, Runnable checkRegistry, Runnable validate) {
        checkRegistry.run();checkOriginal();changes.forEach(Change::check);
        List<Integer> written=new ArrayList<>();List<Change> applied=new ArrayList<>();
        try {
            for(int i:changed) {
                written.add(i);
                if(!Reflect.setOrdinal(rows.get(i).value(),i))throw new IllegalStateException("Debuff ordinal write failed: "+rows.get(i).value().name());
            }
            for(Change change:changes){applied.add(change);change.apply();}
            validate.run();checkRegistry.run();
            for(int i=0;i<rows.size();i++)if(rows.get(i).value().ordinal()!=i)
                throw new IllegalStateException("Debuff repair verification failed at index="+i);
        } catch(RuntimeException|LinkageError failure) {
            Collections.reverse(applied);
            for(Change change:applied)try {change.rollback();}catch(RuntimeException|LinkageError rollback){failure.addSuppressed(rollback);}
            Collections.reverse(written);
            for(int i:written) {
                int actual=rows.get(i).value().ordinal();
                if(actual!=i && actual!=before[i]) {
                    failure.addSuppressed(new IllegalStateException("Debuff ordinal changed externally; did not overwrite "+rows.get(i).value().name()));
                } else if(!Reflect.setOrdinal(rows.get(i).value(),before[i])) {
                    failure.addSuppressed(new IllegalStateException("Debuff ordinal rollback failed: "+rows.get(i).value().name()));
                }
            }
            throw failure;
        }
    }
}
