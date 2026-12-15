export interface User {
    id: string;
    email: string;
    fullName: string;
    roles: string[];
}

export interface AuthResponse extends User {
    token: string;
    refreshToken?: string;
    expiresIn?: number;
}

export interface LoginRequest {
    email: string;
    password: string;
}

export interface RegisterRequest extends LoginRequest {
    fullName: string;
}
