import React, { createContext, useContext, useState, useEffect, type ReactNode } from 'react';
import type { User, LoginRequest, RegisterRequest, AuthResponse } from '../types/auth';
import api from '../api/axiosConfig';

interface AuthContextType {
    user: User | null;
    isAuthenticated: boolean;
    login: (data: LoginRequest) => Promise<void>;
    register: (data: RegisterRequest) => Promise<void>;
    logout: () => Promise<void>;
    loading: boolean;
}

const AuthContext = createContext<AuthContextType | undefined>(undefined);

export const AuthProvider: React.FC<{ children: ReactNode }> = ({ children }) => {
    const [user, setUser] = useState<User | null>(null);
    const [loading, setLoading] = useState(true);

    useEffect(() => {
        const storedUser = localStorage.getItem('user');
        const token = localStorage.getItem('jwt');
        if (storedUser && token) {
            try {
                setUser(JSON.parse(storedUser));
            } catch {
                localStorage.removeItem('jwt');
                localStorage.removeItem('refresh_token');
                localStorage.removeItem('user');
            }
        }
        setLoading(false);
    }, []);

    const login = async (data: LoginRequest) => {
        const response = await api.post<AuthResponse>('/auth/login', data);
        handleAuthSuccess(response.data);
    };

    const register = async (data: RegisterRequest) => {
        const response = await api.post<AuthResponse>('/auth/register', data);
        handleAuthSuccess(response.data);
    };

    const handleAuthSuccess = (data: AuthResponse) => {
        const userData: User = {
            id: data.id,
            email: data.email,
            fullName: data.fullName,
            roles: data.roles,
        };
        localStorage.setItem('jwt', data.token);
        if (data.refreshToken) {
            localStorage.setItem('refresh_token', data.refreshToken);
        }
        localStorage.setItem('user', JSON.stringify(userData));
        setUser(userData);
    };

    const logout = async () => {
        const refreshToken = localStorage.getItem('refresh_token');
        try {
            if (refreshToken) {
                await api.post('/auth/logout', { refreshToken });
            } else if (localStorage.getItem('jwt')) {
                await api.post('/auth/logout');
            }
        } catch {
            // Best-effort server revocation; always clear local session state
        } finally {
            localStorage.removeItem('jwt');
            localStorage.removeItem('refresh_token');
            localStorage.removeItem('user');
            setUser(null);
        }
    };

    return (
        <AuthContext.Provider value={{ user, isAuthenticated: !!user, login, register, logout, loading }}>
            {children}
        </AuthContext.Provider>
    );
};

export const useAuth = () => {
    const context = useContext(AuthContext);
    if (context === undefined) {
        throw new Error('useAuth must be used within an AuthProvider');
    }
    return context;
};
