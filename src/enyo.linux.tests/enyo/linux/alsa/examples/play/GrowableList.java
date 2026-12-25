package enyo.linux.alsa.examples.play;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A list that can grow dynamically until it is frozden.
 */
final class GrowableList<T> {
    /**
     * Returns the element at the specified index.
     * This blocks until the index becomes available, or the list
     * is frozen at a smnaller size.
     * @throws IndexOutOfBoundsException if the index is negative
     *   or greater than or equal to the (known) list size
     */
    public T get(int index) throws InterruptedException {
        lock.lock();
        try {
            while (true) {
                // Use the exception from list.get(index) for
                // negative sizes.
                if (frozen || index < list.size())
                    return list.get(index);
                change.await();
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns true if the list size exceeds a specified size.
     * This can block until the list has reached a specified size
     * or is frozen.
     */
    public boolean sizeGreaterThan(int size) throws InterruptedException {
        lock.lock();
        try {
            while (true) {
                if (list.size() > size)
                    return true;
                if (frozen)
                    return false;
                change.await();
            }
        } finally {
            lock.unlock();
        }

    }

    /**
     * Returns the size of the list.
     * Blocks until the list is {@linkplain #freeze()} frozen and the
     * sizeof list is known.
     */
    public int size() throws InterruptedException {
        lock.lock();
        try {
            while (!frozen)
                change.await();
            return list.size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns the current size of the list.
     * Unlike {@link #size()}, this does not block until the list
     * is frozen.
     * @return the current list size, a nonnegative integer
     */
    public int partialSize() {
        lock.lock();
        try {
            return list.size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Adds an element to the end of the list.
     */
    public void add(T object) {
        lock.lock();
        try {
            if (frozen)
                throw new IllegalStateException("Growable list is frozen");
            list.add(object);
            change.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Freezes the list.
     * No further modifications are possible.
     */
    public void freeze() {
        lock.lock();
        try {
            if (frozen)
                return;
            list.trimToSize();
            frozen = true;
            change.signalAll();
        } finally {
            lock.unlock();
        }
    }

    public boolean isFrozen() {
        return (boolean) FROZEN.getOpaque(this);
    }

    private final ArrayList<T> list = new ArrayList<>();
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition change = lock.newCondition();
    private boolean frozen;
    private static final VarHandle FROZEN;
    static {
        try {
            FROZEN = MethodHandles.lookup()
                .findVarHandle(GrowableList.class, "frozen", boolean.class);
        } catch (Exception e ) {
            throw new InternalError(e);
        }
    }
}
